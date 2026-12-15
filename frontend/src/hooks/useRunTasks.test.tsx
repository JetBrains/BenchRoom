// @vitest-environment jsdom
import { act, cleanup, renderHook } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { api } from "../api/client";
import type { TaskInstanceSummary, ValidationJob } from "../api/types";
import { useRunTasks } from "./useRunTasks";

vi.mock("../api/client", () => ({
  api: { getValidationJobs: vi.fn(), getBatchTaskPage: vi.fn(), getBatchTaskStats: vi.fn() },
}));

const getValidationJobs = vi.mocked(api.getValidationJobs);
const getBatchTaskStats = vi.mocked(api.getBatchTaskStats);
const getBatchTaskPage = vi.mocked(api.getBatchTaskPage);

function job(id: string, batchId: string | null): ValidationJob {
  return {
    id,
    pipelineRunId: "run-1",
    taskInstanceId: batchId,
    status: "SUCCESS",
    createdAt: "2026-08-01T00:00:00Z",
    updatedAt: "2026-08-01T00:00:00Z",
    errorMessage: null,
    webUrl: null,
  };
}

function task(instanceId: string): TaskInstanceSummary {
  return {
    instance_id: instanceId,
    status: "PENDING",
    change_id: "1",
    repo: "org/repo",
    is_commit: false,
  };
}

function deferred<T>(): { promise: Promise<T>; resolve: (value: T) => void } {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((res) => {
    resolve = res;
  });
  return { promise, resolve };
}

// Both the interval callbacks and the promise continuations they schedule have to
// land inside `act`, otherwise React reports the state updates as unwrapped.
async function tick(ms = 0) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
}

describe("useRunTasks", () => {
  beforeEach(() => {
    vi.useFakeTimers();
    getValidationJobs.mockReset();
    getBatchTaskPage.mockReset();
    getBatchTaskStats.mockReset();
    getBatchTaskStats.mockResolvedValue({ total: 40, pending: 20, running: 10, success: 8, failed: 2, projects: 1 });
    getValidationJobs.mockResolvedValue([]);
    getBatchTaskPage.mockResolvedValue([]);
  });

  afterEach(() => {
    cleanup();
    vi.useRealTimers();
  });

  it("exposes the run's validation jobs, and nothing until they arrive", async () => {
    const jobs = deferred<ValidationJob[]>();
    getValidationJobs.mockReturnValue(jobs.promise);
    const { result } = renderHook(() => useRunTasks("run-1"));

    expect(result.current.jobs).toBeNull();

    jobs.resolve([job("j1", "batch-1")]);
    await tick();

    expect(getValidationJobs).toHaveBeenCalledWith("run-1");
    expect(result.current.jobs?.map((j) => j.id)).toEqual(["j1"]);
  });

  it("derives one batch id per distinct batch and ignores jobs carrying none", async () => {
    getValidationJobs.mockResolvedValue([
      job("j1", "batch-1"),
      job("j2", "batch-1"),
      job("j3", null),
      job("j4", "batch-2"),
    ]);
    const { result } = renderHook(() => useRunTasks("run-1"));

    await tick();

    expect(result.current.batchIds).toEqual(["batch-1", "batch-2"]);
    expect(getBatchTaskPage).toHaveBeenCalledTimes(2);
  });

  it("concatenates the task lists of every batch", async () => {
    getValidationJobs.mockResolvedValue([job("j1", "batch-1"), job("j2", "batch-2")]);
    getBatchTaskPage.mockImplementation((batchId: string) =>
      Promise.resolve(batchId === "batch-1" ? [task("t1"), task("t2")] : [task("t3")]),
    );
    const { result } = renderHook(() => useRunTasks("run-1"));

    await tick();

    expect(result.current.tasks?.map((t) => t.instance_id)).toEqual(["t1", "t2", "t3"]);
  });

  it("resolves to an empty task list for a run without batches", async () => {
    getValidationJobs.mockResolvedValue([job("j1", null)]);
    const { result } = renderHook(() => useRunTasks("run-1"));

    await tick();

    expect(result.current.batchIds).toEqual([]);
    expect(result.current.tasks).toEqual([]);
    expect(getBatchTaskPage).not.toHaveBeenCalled();
  });

  it("makes no requests at all when disabled", async () => {
    const { result } = renderHook(() => useRunTasks("run-1", { enabled: false }));

    await tick();

    expect(getValidationJobs).not.toHaveBeenCalled();
    expect(getBatchTaskPage).not.toHaveBeenCalled();
    expect(result.current.jobs).toEqual([]);
    expect(result.current.tasks).toEqual([]);
  });

  it("does not restart the task fetch when a poll names the same batches", async () => {
    // A fresh array per call: the refreshed job list has a new identity but the
    // same batch in it, which is exactly what must not count as a change.
    getValidationJobs.mockImplementation(() => Promise.resolve([job("j1", "batch-1")]));
    const { result } = renderHook(() => useRunTasks("run-1", { pollMs: 1000 }));

    await tick();
    expect(getBatchTaskPage).toHaveBeenCalledTimes(1);

    await tick(1000);
    await tick();

    // Keying on the array identity would restart the effect and fire an immediate
    // fetch on top of the poll's own one, taking the count to three.
    expect(getValidationJobs).toHaveBeenCalledTimes(2);
    expect(getBatchTaskPage).toHaveBeenCalledTimes(2);
    expect(result.current.batchIds).toEqual(["batch-1"]);
  });

  it("fetches 50 rows total across 25 batches while counting all 1000 tasks", async () => {
    const jobs = Array.from({ length: 25 }, (_, i) => job(`j${i}`, `batch-${String(i).padStart(2, "0")}`));
    getValidationJobs.mockResolvedValue(jobs);
    getBatchTaskPage.mockImplementation(async (batchId, count) =>
      Array.from({ length: Math.min(40, count) }, (_, i) => task(`${batchId}-${i}`)),
    );
    const { result, rerender } = renderHook(({ visible }) => useRunTasks("run-1", { visible }), {
      initialProps: { visible: 50 },
    });
    await tick();

    expect(result.current.tasks).toHaveLength(50);
    expect(getBatchTaskPage.mock.calls).toEqual([["batch-00", 50], ["batch-01", 10]]);
    expect(getBatchTaskStats).toHaveBeenCalledTimes(25);
    expect(result.current.stats).toMatchObject({ total: 1000, pending: 500, running: 250, accepted: 200, rejected: 50 });

    getBatchTaskPage.mockClear();
    rerender({ visible: 100 });
    await tick();

    expect(result.current.tasks).toHaveLength(100);
    expect(getBatchTaskPage.mock.calls).toEqual([["batch-00", 100], ["batch-01", 60], ["batch-02", 20]]);
    expect(getBatchTaskStats).toHaveBeenCalledTimes(25); // Loading more does not refetch statistics.
  });

  it("keeps stable batch order when jobs are returned in a different order", async () => {
    getValidationJobs.mockResolvedValue([job("j2", "batch-2"), job("j1", "batch-1")]);
    const { result } = renderHook(() => useRunTasks("run-1", { pollMs: 1000 }));

    await tick();
    expect(result.current.batchIds).toEqual(["batch-1", "batch-2"]);

    getValidationJobs.mockResolvedValue([job("j1", "batch-1"), job("j2", "batch-2")]);
    await tick(1000);

    expect(getBatchTaskPage).toHaveBeenCalledTimes(4);
  });

  it("does not report partial counts as progress when a stats request fails", async () => {
    getValidationJobs.mockResolvedValue([job("j1", "batch-1"), job("j2", "batch-2")]);
    getBatchTaskStats.mockRejectedValue(new Error("stats unavailable"));
    getBatchTaskPage.mockResolvedValue([task("t1")]);
    const { result } = renderHook(() => useRunTasks("run-1"));

    await tick();

    expect(result.current.stats).toBeNull();
    expect(result.current.error).toBe("stats unavailable");
  });
});
