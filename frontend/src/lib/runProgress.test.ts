import { beforeEach, describe, expect, it, vi } from "vitest";
import { api } from "../api/client";
import type { TaskInstanceStats, ValidationJob } from "../api/types";
import { fetchRunProgress } from "./runProgress";

vi.mock("../api/client", () => ({
  api: { getValidationJobs: vi.fn(), getBatchTaskStats: vi.fn(), getBatchTaskPage: vi.fn() },
}));

const getValidationJobs = vi.mocked(api.getValidationJobs);
const getBatchTaskStats = vi.mocked(api.getBatchTaskStats);
const getBatchTaskPage = vi.mocked(api.getBatchTaskPage);

function job(batchId: string | null): ValidationJob {
  return {
    id: `job-${batchId}`,
    pipelineRunId: "run-1",
    taskInstanceId: batchId,
    status: "SUCCESS",
  } as ValidationJob;
}

function tallies(partial: Partial<TaskInstanceStats>): TaskInstanceStats {
  return { total: 0, pending: 0, running: 0, success: 0, failed: 0, projects: 0, ...partial };
}

describe("fetchRunProgress", () => {
  beforeEach(() => {
    getValidationJobs.mockReset();
    getBatchTaskStats.mockReset();
    getBatchTaskPage.mockReset();
  });

  it("sums the tallies of every batch in the run", async () => {
    getValidationJobs.mockResolvedValue([job("batch-1"), job("batch-2")]);
    getBatchTaskStats.mockImplementation(async (batchId: string) =>
      batchId === "batch-1"
        ? tallies({ total: 3, pending: 1, success: 2 })
        : tallies({ total: 2, running: 1, failed: 1 }),
    );

    const stats = await fetchRunProgress("run-1");

    expect(stats).toMatchObject({ total: 5, pending: 1, running: 1, accepted: 2, rejected: 1, processed: 3 });
  });

  it("never downloads task rows to work the numbers out", async () => {
    getValidationJobs.mockResolvedValue([job("batch-1")]);
    getBatchTaskStats.mockResolvedValue(tallies({ total: 1, pending: 1 }));

    await fetchRunProgress("run-1");

    expect(getBatchTaskPage).not.toHaveBeenCalled();
  });

  it("asks each distinct batch once", async () => {
    getValidationJobs.mockResolvedValue([job("batch-1"), job("batch-1"), job(null)]);
    getBatchTaskStats.mockResolvedValue(tallies({ total: 1, pending: 1 }));

    await fetchRunProgress("run-1");

    expect(getBatchTaskStats).toHaveBeenCalledTimes(1);
    expect(getBatchTaskStats).toHaveBeenCalledWith("batch-1");
  });

  it("returns null for a run that owns no batch", async () => {
    getValidationJobs.mockResolvedValue([job(null)]);

    expect(await fetchRunProgress("run-1")).toBeNull();
    expect(getBatchTaskStats).not.toHaveBeenCalled();
  });
});
