// @vitest-environment jsdom
import { act, cleanup, render, renderHook, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const STORE_KEY = "benchroom.cache.v1";
const MINUTE_MS = 60 * 1000;

// Entries, in-flight requests and registered loaders all live in module scope,
// which is most of what these tests are about — so each one gets a fresh module
// registry over cleared storage, or the previous test's value would paint the
// next one's "first frame".
type Cache = typeof import("./cache");
let cache: Cache;

beforeEach(async () => {
  sessionStorage.clear();
  // Installed before the import so that the module's hydrate() reads the fake
  // clock as well.
  vi.useFakeTimers();
  vi.resetModules();
  cache = await import("./cache");
});

afterEach(() => {
  // Unmount before dropping the fake timers, so the polling intervals are
  // cleared on the same clock they were scheduled on.
  cleanup();
  vi.useRealTimers();
  vi.restoreAllMocks();
});

// Every poll here is a timer firing a promise chain (loader, cache write, emit),
// so the two queues have to be drained together: the async advance yields to
// pending promises, and act commits the re-renders they cause.
async function tick(ms = 0): Promise<void> {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
}

function stored(): Record<string, { value: unknown; at: number }> {
  return JSON.parse(sessionStorage.getItem(STORE_KEY) ?? "{}");
}

function Probe({ cacheKey, loader }: { cacheKey: string | null; loader: () => Promise<unknown> }) {
  const { value, error } = cache.useCached(cacheKey, loader);
  return <span>{error ?? String(value)}</span>;
}

describe("useCached", () => {
  it("loads the value once on first mount and reports it", async () => {
    const loader = vi.fn(async () => 41);
    const { result } = renderHook(() => cache.useCached("stats", loader));

    expect(result.current).toMatchObject({ value: null, loaded: false, error: null });
    await tick();
    expect(result.current).toMatchObject({ value: 41, loaded: true, error: null });
    expect(loader).toHaveBeenCalledTimes(1);
  });

  it("paints the cached value on the very first frame of a later mount", async () => {
    const loader = vi.fn(async () => 41);
    const first = renderHook(() => cache.useCached("stats", loader));
    await tick();
    first.unmount();

    const { result } = renderHook(() => cache.useCached("stats", loader));
    // Read before any flush: this is the frame that would otherwise be empty.
    expect(result.current).toMatchObject({ value: 41, loaded: true, error: null });

    await tick();
    expect(loader).toHaveBeenCalledTimes(1);
  });

  it("starts a single request when two components mount the same key together", async () => {
    const loader = vi.fn(async () => 7);
    render(
      <>
        <Probe cacheKey="stats" loader={loader} />
        <Probe cacheKey="stats" loader={loader} />
      </>,
    );

    await tick();
    expect(loader).toHaveBeenCalledTimes(1);
    expect(screen.getAllByText("7")).toHaveLength(2);
  });

  it("refetches once the ttl has elapsed", async () => {
    let next = 1;
    const loader = vi.fn(async () => next++);
    const { result } = renderHook(() => cache.useCached("stats", loader, 5_000));

    await tick();
    expect(result.current.value).toBe(1);

    await tick(5_000);
    expect(loader).toHaveBeenCalledTimes(2);
    expect(result.current.value).toBe(2);
  });

  it("stops polling once the last component using the key unmounts", async () => {
    const loader = vi.fn(async () => 1);
    const { unmount } = renderHook(() => cache.useCached("stats", loader, 5_000));
    await tick();
    unmount();

    await tick(30_000);
    expect(loader).toHaveBeenCalledTimes(1);
  });

  it("makes no request at all for a null key", async () => {
    const loader = vi.fn(async () => 1);
    const { result } = renderHook(() => cache.useCached(null, loader));

    expect(result.current).toMatchObject({ value: null, loaded: false, error: null });
    await tick(30_000);
    await act(async () => {
      await result.current.reload();
    });
    expect(loader).not.toHaveBeenCalled();
  });
});

describe("failures", () => {
  it("keeps serving the last value when a refresh fails", async () => {
    let fail = false;
    const loader = vi.fn(async () => {
      if (fail) throw new Error("orchestrator unreachable");
      return "ok";
    });
    const { result } = renderHook(() => cache.useCached("stats", loader, 5_000));
    await tick();

    fail = true;
    await tick(5_000);

    expect(loader).toHaveBeenCalledTimes(2);
    expect(result.current).toMatchObject({
      value: "ok",
      loaded: true,
      error: "orchestrator unreachable",
    });
    // The persisted half must survive the failure too, so a reload still paints.
    expect(stored()).toMatchObject({ stats: { value: "ok" } });
  });

  it("clears the error once a later attempt succeeds", async () => {
    let fail = false;
    const loader = vi.fn(async () => {
      if (fail) throw new Error("orchestrator unreachable");
      return "ok";
    });
    const { result } = renderHook(() => cache.useCached("stats", loader, 5_000));
    await tick();

    fail = true;
    await tick(5_000);
    expect(result.current.error).toBe("orchestrator unreachable");

    fail = false;
    await tick(5_000);
    expect(result.current).toMatchObject({ value: "ok", loaded: true, error: null });
  });

  it("reports a readable message when a loader rejects with something other than an Error", async () => {
    const loader = vi.fn(async () => {
      throw "gateway timeout";
    });
    const { result } = renderHook(() => cache.useCached("stats", loader));

    await tick();
    expect(result.current.error).toBe("gateway timeout");
  });
});

describe("reload", () => {
  it("refetches while the entry is still fresh and resolves with the new value cached", async () => {
    let next = 1;
    const loader = vi.fn(async () => next++);
    const { result } = renderHook(() => cache.useCached("stats", loader, 5 * MINUTE_MS));
    await tick();

    await act(async () => {
      await result.current.reload();
    });

    expect(loader).toHaveBeenCalledTimes(2);
    expect(result.current.value).toBe(2);
  });
});

describe("refreshCached", () => {
  it("refetches a key whose loader a mounted page registered", async () => {
    let next = 1;
    const loader = vi.fn(async () => next++);
    const { result } = renderHook(() => cache.useCached(cache.RUNS_CACHE_KEY, loader, 5 * MINUTE_MS));
    await tick();

    await act(async () => {
      await cache.refreshCached(cache.RUNS_CACHE_KEY);
    });

    expect(loader).toHaveBeenCalledTimes(2);
    expect(result.current.value).toBe(2);
  });

  it("does nothing for a key nobody has loaded", async () => {
    const loader = vi.fn(async () => 1);
    renderHook(() => cache.useCached("stats", loader));
    await tick();

    await expect(cache.refreshCached("runs:never-mounted")).resolves.toBeUndefined();
    expect(loader).toHaveBeenCalledTimes(1);
  });
});

describe("sessionStorage", () => {
  it("hydrates the first frame of a fresh module registry from what was persisted", async () => {
    const first = renderHook(() => cache.useCached("stats", vi.fn(async () => 41)));
    await tick();
    expect(stored()).toMatchObject({ stats: { value: 41 } });
    first.unmount();

    vi.resetModules();
    cache = await import("./cache");

    const loader = vi.fn(async () => 99);
    const { result } = renderHook(() => cache.useCached("stats", loader));
    expect(result.current).toMatchObject({ value: 41, loaded: true });

    await tick();
    expect(loader).not.toHaveBeenCalled();
  });

  it("drops a persisted entry that is older than an hour", async () => {
    sessionStorage.setItem(
      STORE_KEY,
      JSON.stringify({ stats: { value: 41, at: Date.now() - 61 * MINUTE_MS } }),
    );
    vi.resetModules();
    cache = await import("./cache");

    const loader = vi.fn(async () => 7);
    const { result } = renderHook(() => cache.useCached("stats", loader));
    expect(result.current).toMatchObject({ value: null, loaded: false });

    await tick();
    expect(result.current.value).toBe(7);
  });

  it("still hydrates a persisted entry from just under the hour", async () => {
    sessionStorage.setItem(
      STORE_KEY,
      JSON.stringify({ stats: { value: 41, at: Date.now() - 59 * MINUTE_MS } }),
    );
    vi.resetModules();
    cache = await import("./cache");

    const loader = vi.fn(async () => 7);
    const { result } = renderHook(() => cache.useCached("stats", loader));
    // Stale enough to be refetched, but it is what the page paints meanwhile.
    expect(result.current).toMatchObject({ value: 41, loaded: true });

    await tick();
    expect(loader).toHaveBeenCalledTimes(1);
    expect(result.current.value).toBe(7);
  });

  it("keeps working in memory when the write to storage is refused", async () => {
    vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
      throw new Error("quota exceeded");
    });
    const loader = vi.fn(async () => 41);
    const { result } = renderHook(() => cache.useCached("stats", loader));

    await tick();
    expect(result.current).toMatchObject({ value: 41, loaded: true, error: null });
  });
});

describe("concurrency gate", () => {
  const KEYS = ["a", "b", "c", "d", "e", "f", "g", "h"];

  it("runs at most six loaders at a time and admits the next one as they finish", async () => {
    const started: string[] = [];
    const release = new Map<string, () => void>();
    const loaders: Record<string, () => Promise<string>> = {};
    for (const key of KEYS) {
      loaders[key] = () =>
        new Promise<string>((resolve) => {
          started.push(key);
          release.set(key, () => resolve(key));
        });
    }

    render(
      <>
        {KEYS.map((key) => (
          <Probe key={key} cacheKey={key} loader={loaders[key]} />
        ))}
      </>,
    );
    await tick();
    expect(started).toEqual(KEYS.slice(0, 6));

    release.get("a")!();
    await tick();
    expect(started).toEqual(KEYS.slice(0, 7));

    release.get("b")!();
    await tick();
    expect(started).toEqual(KEYS);
  });
});
