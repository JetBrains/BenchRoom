// @vitest-environment jsdom
import { act, cleanup, renderHook } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { useAsync } from "./useAsync";

interface Deferred<T> {
  promise: Promise<T>;
  resolve: (value: T) => void;
  reject: (reason: unknown) => void;
}

function deferred<T>(): Deferred<T> {
  let resolve!: (value: T) => void;
  let reject!: (reason: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

// Both the interval callbacks and the promise continuations they schedule have to
// land inside `act`, otherwise React reports the state updates as unwrapped.
async function tick(ms = 0) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
}

describe("useAsync", () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });

  afterEach(() => {
    cleanup();
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it("starts out loading and exposes the value the loader resolves with", async () => {
    const response = deferred<string>();
    const { result } = renderHook(() => useAsync(() => response.promise));

    expect(result.current.loading).toBe(true);
    expect(result.current.data).toBeNull();

    response.resolve("loaded");
    await tick();

    expect(result.current.data).toBe("loaded");
    expect(result.current.loading).toBe(false);
    expect(result.current.error).toBeNull();
  });

  it("reports a failed load as the error's message and keeps no data", async () => {
    const response = deferred<string>();
    const { result } = renderHook(() => useAsync(() => response.promise));

    response.reject(new Error("run not found"));
    await tick();

    expect(result.current.error).toBe("run not found");
    expect(result.current.data).toBeNull();
    expect(result.current.loading).toBe(false);
  });

  it("reports a rejection that is not an Error as a readable message", async () => {
    const response = deferred<string>();
    const { result } = renderHook(() => useAsync(() => response.promise));

    response.reject("gateway timeout");
    await tick();

    expect(result.current.error).toBe("gateway timeout");
    expect(result.current.loading).toBe(false);
  });

  it("does not let a superseded response overwrite newer data", async () => {
    const slow = deferred<string>();
    const fast = deferred<string>();
    const load = vi.fn((id: string) => (id === "a" ? slow.promise : fast.promise));
    const { result, rerender } = renderHook(
      ({ id }: { id: string }) => useAsync(() => load(id), [id]),
      { initialProps: { id: "a" } },
    );

    rerender({ id: "b" });

    // The order the two responses arrive in is the whole point, so they are
    // resolved in separate steps: "b" answers first, then the stale "a" lands.
    fast.resolve("data-b");
    await tick();
    expect(result.current.data).toBe("data-b");

    slow.resolve("data-a");
    await tick();

    expect(result.current.data).toBe("data-b");
    expect(result.current.error).toBeNull();
    expect(load).toHaveBeenCalledTimes(2);
  });

  it("does not let a superseded rejection clobber the current data", async () => {
    const slow = deferred<string>();
    const fast = deferred<string>();
    const load = vi.fn((id: string) => (id === "a" ? slow.promise : fast.promise));
    const { result, rerender } = renderHook(
      ({ id }: { id: string }) => useAsync(() => load(id), [id]),
      { initialProps: { id: "a" } },
    );

    rerender({ id: "b" });

    fast.resolve("data-b");
    await tick();
    slow.reject(new Error("stale request failed"));
    await tick();

    expect(result.current.error).toBeNull();
    expect(result.current.data).toBe("data-b");
    expect(result.current.loading).toBe(false);
  });

  it("re-runs the loader on the poll interval without going back to loading", async () => {
    const first = deferred<string>();
    const second = deferred<string>();
    const load = vi
      .fn<() => Promise<string>>()
      .mockReturnValueOnce(first.promise)
      .mockReturnValueOnce(second.promise);
    const { result } = renderHook(() => useAsync(load, [], 1000));

    first.resolve("v1");
    await tick();
    expect(result.current.loading).toBe(false);

    await tick(1000);

    expect(load).toHaveBeenCalledTimes(2);
    // A poll is a background refresh: raising the spinner would blank a view that
    // already has perfectly good data on it.
    expect(result.current.loading).toBe(false);
    expect(result.current.data).toBe("v1");

    second.resolve("v2");
    await tick();

    expect(result.current.data).toBe("v2");
    expect(result.current.loading).toBe(false);
  });

  it("loads once and never polls when no interval is given", async () => {
    const load = vi.fn(() => Promise.resolve("v"));
    renderHook(() => useAsync(load));

    await tick();
    await tick(60_000);

    expect(load).toHaveBeenCalledTimes(1);
  });

  it("re-runs the loader when reload is called", async () => {
    const load = vi.fn(() => Promise.resolve("v"));
    const { result } = renderHook(() => useAsync(load));

    await tick();
    expect(load).toHaveBeenCalledTimes(1);

    act(() => {
      result.current.reload();
    });
    await tick();

    expect(load).toHaveBeenCalledTimes(2);
    expect(result.current.data).toBe("v");
    expect(result.current.loading).toBe(false);
  });

  it("stays quiet when a response arrives after the component is gone", async () => {
    const consoleError = vi.spyOn(console, "error").mockImplementation(() => {});
    const response = deferred<string>();
    const { unmount } = renderHook(() => useAsync(() => response.promise));

    unmount();
    response.resolve("late");
    await tick();

    expect(consoleError).not.toHaveBeenCalled();
  });

  it("stops polling once unmounted", async () => {
    const load = vi.fn(() => Promise.resolve("v"));
    const { unmount } = renderHook(() => useAsync(load, [], 1000));

    await tick();
    expect(load).toHaveBeenCalledTimes(1);

    unmount();
    await tick(5000);

    expect(load).toHaveBeenCalledTimes(1);
  });
});
