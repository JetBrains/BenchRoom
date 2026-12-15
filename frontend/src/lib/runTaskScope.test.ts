import { beforeEach, describe, expect, it, vi } from "vitest";
import { api } from "../api/client";
import type { PipelineRun } from "../api/types";
import { fetchUnbatchedTaskPage, fetchUnbatchedTaskStats, unbatchedTaskScope } from "./runTaskScope";

vi.mock("../api/client", () => ({
  api: {
    getSearchRunTaskPage: vi.fn(),
    getSearchRunTaskStats: vi.fn(),
    getCollectionTaskPage: vi.fn(),
    getCollectionTaskStats: vi.fn(),
  },
}));

const getSearchRunTaskPage = vi.mocked(api.getSearchRunTaskPage);
const getSearchRunTaskStats = vi.mocked(api.getSearchRunTaskStats);
const getCollectionTaskPage = vi.mocked(api.getCollectionTaskPage);
const getCollectionTaskStats = vi.mocked(api.getCollectionTaskStats);

function searchRun(tracksFoundTasks?: boolean): PipelineRun {
  return {
    id: "run-1",
    collection: { id: "col-1" },
    parameters: { presetName: "p", searchParameters: { maxTasksToFind: 10 } },
    tracksFoundTasks,
  } as PipelineRun;
}

function validationRun(): PipelineRun {
  return {
    id: "run-2",
    collection: { id: "col-1" },
    parameters: { presetName: "p", validationParameters: {} },
  } as PipelineRun;
}

describe("unbatchedTaskScope", () => {
  it("lists what a search run found once its tasks are recorded against it", () => {
    expect(unbatchedTaskScope(searchRun(true))).toBe("found");
  });

  it("lists nothing for a search run that predates recording, rather than its whole dataset", () => {
    expect(unbatchedTaskScope(searchRun(false))).toBe("untracked");
    expect(unbatchedTaskScope(searchRun(undefined))).toBe("untracked");
  });

  it("keeps the dataset fallback for a validation run without batches", () => {
    expect(unbatchedTaskScope(validationRun())).toBe("dataset");
  });
});

describe("fetching unbatched tasks", () => {
  beforeEach(() => {
    for (const mock of [getSearchRunTaskPage, getSearchRunTaskStats, getCollectionTaskPage, getCollectionTaskStats]) {
      mock.mockReset();
    }
  });

  it("asks for the tasks a search run found, never its dataset", async () => {
    getSearchRunTaskPage.mockResolvedValue([]);
    getSearchRunTaskStats.mockResolvedValue({ total: 0, pending: 0, running: 0, success: 0, failed: 0, projects: 0 });

    await fetchUnbatchedTaskPage(searchRun(true), "found", 50);
    await fetchUnbatchedTaskStats(searchRun(true), "found");

    expect(getSearchRunTaskPage).toHaveBeenCalledWith("run-1", 50);
    expect(getSearchRunTaskStats).toHaveBeenCalledWith("run-1");
    expect(getCollectionTaskPage).not.toHaveBeenCalled();
    expect(getCollectionTaskStats).not.toHaveBeenCalled();
  });

  it("requests nothing for an untracked search run", async () => {
    expect(await fetchUnbatchedTaskPage(searchRun(false), "untracked", 50)).toEqual([]);
    expect(await fetchUnbatchedTaskStats(searchRun(false), "untracked")).toBeNull();

    expect(getSearchRunTaskPage).not.toHaveBeenCalled();
    expect(getCollectionTaskPage).not.toHaveBeenCalled();
  });
});
