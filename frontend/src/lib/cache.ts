import { useCallback, useEffect, useRef, useSyncExternalStore } from "react";

// A tiny stale-while-revalidate cache for small, pollable payloads.
//
// The point is what the user sees: a page paints from cache on the first frame
// and the numbers update in place, instead of every mount replaying the same
// request cascade with empty cells in between. Entries live in module memory (so
// navigating away and back is free) and in sessionStorage (so a page reload is
// too). Only small derived values belong here — never raw task lists.

const STORE_KEY = "benchroom.cache.v1";
const MAX_AGE_MS = 60 * 60 * 1000;
// Heavy loaders would otherwise saturate the browser's connection pool and hold
// up the requests the page is actually waiting on. Six matches what browsers
// allow per host over HTTP/1.1, which is what the dev proxy speaks.
const MAX_IN_FLIGHT = 6;

interface Entry<T> {
  value: T;
  at: number;
}

export interface Cached<T> {
  /** Last known value, possibly stale. Null only when nothing was ever loaded. */
  value: T | null;
  /** False only before the very first successful load of this key. */
  loaded: boolean;
  /** Why the most recent attempt failed. A cached value stays readable alongside it. */
  error: string | null;
}

/** The runs list, owned by the Runs page and refreshed by the launcher. */
export const RUNS_CACHE_KEY = "runs:50";

const entries = new Map<string, Entry<unknown>>(hydrate());
// Not persisted: a failure describes the last attempt, not the value.
const errors = new Map<string, string>();
// Snapshots handed to useSyncExternalStore. Rebuilt only when a key changes, so
// repeated reads keep returning the same object.
const views = new Map<string, Cached<unknown>>();
const inFlight = new Map<string, Promise<void>>();
// Last loader seen for a key, so a refresh can be requested from outside the
// component that owns it. Same key means an equivalent loader, so one left
// behind by an unmounted page is harmless.
const loaders = new Map<string, () => Promise<unknown>>();
const listeners = new Map<string, Set<() => void>>();
const queue: (() => void)[] = [];
let running = 0;

function hydrate(): [string, Entry<unknown>][] {
  try {
    const raw = sessionStorage.getItem(STORE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw) as Record<string, Entry<unknown>>;
    const now = Date.now();
    return Object.entries(parsed).filter(([, e]) => now - e.at < MAX_AGE_MS);
  } catch {
    return [];
  }
}

function persist(): void {
  try {
    sessionStorage.setItem(STORE_KEY, JSON.stringify(Object.fromEntries(entries)));
  } catch {
    // Quota or disabled storage: the in-memory half of the cache still works.
  }
}

function refreshView(key: string): Cached<unknown> {
  const entry = entries.get(key);
  const view: Cached<unknown> = {
    value: entry ? entry.value : null,
    loaded: entry !== undefined,
    error: errors.get(key) ?? null,
  };
  views.set(key, view);
  return view;
}

function viewOf(key: string): Cached<unknown> {
  return views.get(key) ?? refreshView(key);
}

function emit(key: string): void {
  refreshView(key);
  listeners.get(key)?.forEach((cb) => cb());
}

function subscribe(key: string, cb: () => void): () => void {
  const set = listeners.get(key) ?? new Set();
  listeners.set(key, set);
  set.add(cb);
  return () => {
    set.delete(cb);
    if (set.size === 0) listeners.delete(key);
  };
}

function pump(): void {
  while (running < MAX_IN_FLIGHT && queue.length > 0) {
    running++;
    queue.shift()!();
  }
}

function gate(task: () => Promise<void>): Promise<void> {
  return new Promise((resolve) => {
    queue.push(() => {
      void task().finally(() => {
        running--;
        resolve();
        pump();
      });
    });
    pump();
  });
}

/**
 * Refetches [key] unless a fetch is already running or the entry is still fresh.
 * Resolves when the value the caller asked for is in the cache — either the fetch
 * this call started, or the one that was already on its way.
 */
function revalidate<T>(key: string, loader: () => Promise<T>, ttlMs: number): Promise<void> {
  const running = inFlight.get(key);
  if (running) return running;
  const entry = entries.get(key);
  if (entry && Date.now() - entry.at < ttlMs) return Promise.resolve();

  const run = gate(async () => {
    try {
      const value = await loader();
      entries.set(key, { value, at: Date.now() });
      errors.delete(key);
      persist();
    } catch (err) {
      // Keep serving the previous value; the next tick retries.
      errors.set(key, err instanceof Error ? err.message : String(err));
    }
    emit(key);
  }).finally(() => inFlight.delete(key));
  inFlight.set(key, run);
  return run;
}

export interface CachedState<T> extends Cached<T> {
  /** Refetches now. Await it to show the caller's own pending state. */
  reload: () => Promise<void>;
}

/**
 * Subscribes to a cached value and keeps it fresh every [ttlMs] while mounted.
 * A null [key] disables the entry entirely (no request, no subscription), for
 * rows that already know they have nothing to load.
 */
export function useCached<T>(key: string | null, loader: () => Promise<T>, ttlMs = 10_000): CachedState<T> {
  const loaderRef = useRef(loader);
  loaderRef.current = loader;

  const sub = useCallback((cb: () => void) => (key ? subscribe(key, cb) : () => {}), [key]);
  const snapshot = useCallback(() => (key ? (viewOf(key) as Cached<T>) : EMPTY), [key]);
  const view = useSyncExternalStore(sub, snapshot, snapshot);

  useEffect(() => {
    if (!key) return;
    const tick = () => revalidate(key, () => loaderRef.current(), ttlMs);
    loaders.set(key, () => loaderRef.current());
    tick();
    const id = window.setInterval(tick, ttlMs);
    return () => window.clearInterval(id);
  }, [key, ttlMs]);

  // Deliberately keeps the current value on screen: a manual refresh that blanks
  // the list first reads as "the data went away", and the fetch usually returns
  // something nearly identical anyway.
  const reload = useCallback(
    () => (key ? revalidate(key, () => loaderRef.current(), 0) : Promise.resolve()),
    [key],
  );

  return { ...view, reload };
}

const EMPTY: Cached<never> = { value: null, loaded: false, error: null };

/**
 * Refetches [key] now, for when something outside its page changed the answer.
 * The cached value keeps showing until the new one lands, and a key nobody has
 * loaded yet is a no-op — whoever mounts next fetches it anyway.
 */
export function refreshCached(key: string): Promise<void> {
  const loader = loaders.get(key);
  return loader ? revalidate(key, loader, 0) : Promise.resolve();
}
