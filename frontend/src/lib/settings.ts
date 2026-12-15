import { useSyncExternalStore } from "react";
import type { RunEnvParameters } from "../api/types";
import { MAX_TASKS_PER_RUN } from "./validationBatching";

// Client-side, browser-local state for things the backend has no home for:
// personal access tokens, preset tags, per-preset run defaults and the
// quick-guide flag. It lives in localStorage and is labelled as such in the UI.
// Tokens ARE functional: they're attached to run requests as RunEnvParameters,
// matching the orchestrator's per-request credential model.

interface Store<T> {
  get(): T;
  set(next: T | ((prev: T) => T)): void;
  subscribe(cb: () => void): () => void;
}

function createStore<T>(key: string, initial: T): Store<T> {
  const listeners = new Set<() => void>();
  let cache: T | undefined;

  function read(): T {
    if (cache !== undefined) return cache;
    try {
      const raw = localStorage.getItem(key);
      cache = raw ? ({ ...initial, ...(JSON.parse(raw) as object) } as T) : initial;
    } catch {
      cache = initial;
    }
    return cache;
  }

  return {
    get: read,
    set(next) {
      const value = typeof next === "function" ? (next as (p: T) => T)(read()) : next;
      cache = value;
      try {
        localStorage.setItem(key, JSON.stringify(value));
      } catch {
        // Ignore quota / disabled storage — state stays in-memory for the session.
      }
      listeners.forEach((cb) => cb());
    },
    subscribe(cb) {
      listeners.add(cb);
      return () => listeners.delete(cb);
    },
  };
}

function useStore<T>(store: Store<T>): T {
  return useSyncExternalStore(store.subscribe, store.get, store.get);
}

// ---- Tokens (RunEnvParameters) ----

export const EMPTY_TOKENS: RunEnvParameters = {
  githubToken: "",
  litellmToken: "",
  litellmBaseUrl: "",
  youtrackToken: "",
  jiraToken: "",
};

// Settings that always hold a value, so they say nothing about whether the user set any credential.
const NON_CREDENTIAL_KEYS: ReadonlySet<keyof RunEnvParameters> = new Set(["litellmBaseUrl"]);

const tokenStore = createStore<RunEnvParameters>("benchroom.tokens", EMPTY_TOKENS);

export function useTokens(): RunEnvParameters {
  return useStore(tokenStore);
}
/** Current tokens outside of React, for callbacks that must not close over stale state. */
export function getTokens(): RunEnvParameters {
  return tokenStore.get();
}
export function setTokens(patch: Partial<RunEnvParameters>): void {
  tokenStore.set((prev) => ({ ...prev, ...patch }));
}

// Only non-empty token fields are sent; blanks let local runs fall back to the
// orchestrator's own env. Returns undefined when nothing is set at all.
export function tokensForRequest(): RunEnvParameters | undefined {
  const stored = tokenStore.get();
  // Only current fields are copied so stale browser settings cannot be sent with a run.
  const keys = Object.keys(EMPTY_TOKENS) as (keyof RunEnvParameters)[];
  const t = Object.fromEntries(keys.map((key) => [key, stored[key]])) as unknown as RunEnvParameters;
  const anySecret = keys.some((key) => !NON_CREDENTIAL_KEYS.has(key) && t[key]);
  if (!anySecret) return undefined;
  return t;
}

// ---- Quick-guide flag ----

const guideStore = createStore<{ helpSeen: boolean }>("benchroom.guide", {
  helpSeen: false,
});
export function useGuide() {
  return useStore(guideStore);
}
export function markHelpSeen(): void {
  guideStore.set({ helpSeen: true });
}

// ---- Local settings ----

export function clearLocalSettings(): void {
  for (const key of Object.keys(localStorage)) {
    if (key.startsWith("benchroom.") && key !== "benchroom.theme") localStorage.removeItem(key);
  }
  tokenStore.set(EMPTY_TOKENS);
  guideStore.set({ helpSeen: false });
  tagStore.set({});
  runDefaultsStore.set({});
}

// ---- Preset tags (client-only organisation) ----

const tagStore = createStore<Record<string, string[]>>("benchroom.presetTags", {});
export function usePresetTags(): Record<string, string[]> {
  return useStore(tagStore);
}
export function setPresetTags(presetId: string, tags: string[]): void {
  tagStore.set((prev) => ({ ...prev, [presetId]: tags }));
}
export function getPresetTags(presetId: string): string[] {
  return tagStore.get()[presetId] ?? [];
}

// ---- Per-preset run defaults (seed the launcher) ----

// No build count: the launcher recommends one from the run's task count.
export interface RunDefaults {
  maxTasksToFind: number;
  maxTasksToValidate: number | null;
}
// Search and validation pull in opposite directions here. A search spends
// TeamCity time looking for work nobody asked for, so its cap is small on
// purpose — raise it per preset when you mean to. Validation only ever works
// through tasks that are already in a dataset, and leaving some of them
// unvalidated is the failure mode, so it defaults to the top of its range.
export const DEFAULT_RUN_DEFAULTS: RunDefaults = {
  maxTasksToFind: 10,
  maxTasksToValidate: MAX_TASKS_PER_RUN,
};
const runDefaultsStore = createStore<Record<string, RunDefaults>>("benchroom.runDefaults", {});
export function getRunDefaults(presetId: string): RunDefaults {
  return runDefaultsStore.get()[presetId] ?? DEFAULT_RUN_DEFAULTS;
}
export function setRunDefaults(presetId: string, defaults: RunDefaults): void {
  runDefaultsStore.set((prev) => ({ ...prev, [presetId]: defaults }));
}
