// @vitest-environment jsdom
import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { api } from "../api/client";
import type { PipelineRun, TaskInstanceStats, TaskInstanceSummary, ValidationJob } from "../api/types";
import { RunDetail } from "./RunDetail";

vi.mock("../api/client", () => ({
  api: {
    getRun: vi.fn(),
    getMe: vi.fn(),
    getRunConfig: vi.fn(),
    getValidationJobs: vi.fn(),
    getBatchTaskPage: vi.fn(),
    getBatchTaskStats: vi.fn(),
    getSearchRunTaskPage: vi.fn(),
    getSearchRunTaskStats: vi.fn(),
    getCollectionTaskPage: vi.fn(),
    getCollectionTaskStats: vi.fn(),
  },
}));

vi.mock("../app/context", () => ({ useApp: () => ({ toast: vi.fn() }) }));

const mocked = vi.mocked(api);

function searchRun(tracksFoundTasks: boolean): PipelineRun {
  return {
    id: "run-1",
    collection: { id: "col-1", tag: "my-dataset", ownerEmail: "me@x", createdAt: "", updatedAt: "" },
    parameters: { presetName: "p", searchParameters: { maxTasksToFind: 10 }, validationParameters: null },
    ownerEmail: "me@x",
    tracksFoundTasks,
    createdAt: "2026-08-01T00:00:00Z",
    updatedAt: "2026-08-01T00:00:00Z",
    status: "FINISHED",
  } as PipelineRun;
}

function task(instanceId: string): TaskInstanceSummary {
  return { instance_id: instanceId, status: "PENDING", change_id: "1", repo: "org/repo", is_commit: false };
}

function tallies(total: number): TaskInstanceStats {
  return { total, pending: total, running: 0, success: 0, failed: 0, projects: 1 };
}

describe("RunDetail of a search run", () => {
  beforeEach(() => {
    vi.resetAllMocks();
    mocked.getMe.mockResolvedValue({ email: "me@x", role: "USER" });
    mocked.getRunConfig.mockRejectedValue(new Error("no config"));
    mocked.getValidationJobs.mockResolvedValue([]);
    mocked.getBatchTaskPage.mockResolvedValue([]);
    mocked.getSearchRunTaskPage.mockResolvedValue([task("found-1"), task("found-2")]);
    mocked.getSearchRunTaskStats.mockResolvedValue(tallies(2));
    mocked.getCollectionTaskPage.mockResolvedValue([task("found-1"), task("found-2"), task("someone-elses")]);
    mocked.getCollectionTaskStats.mockResolvedValue(tallies(3));
  });

  afterEach(cleanup);

  it("lists only the tasks the run found, not the rest of its dataset", async () => {
    mocked.getRun.mockResolvedValue(searchRun(true));

    render(<RunDetail id="run-1" />);

    expect(await screen.findByText("found-1")).toBeTruthy();
    expect(screen.getByText("Tasks found by this run")).toBeTruthy();
    expect(screen.queryByText("someone-elses")).toBeNull();
    expect(mocked.getCollectionTaskPage).not.toHaveBeenCalled();
  });

  it("points a run that predates task tracking at its dataset instead of listing the dataset as its own", async () => {
    mocked.getRun.mockResolvedValue(searchRun(false));

    render(<RunDetail id="run-1" />);

    expect(await screen.findByText("Open the dataset")).toBeTruthy();
    expect(screen.getByText(/started before BenchRoom recorded which tasks a search run finds/)).toBeTruthy();
    expect(screen.queryByText("someone-elses")).toBeNull();
    expect(mocked.getCollectionTaskPage).not.toHaveBeenCalled();
    expect(mocked.getSearchRunTaskPage).not.toHaveBeenCalled();
  });
});

describe("RunDetail of a search run that found nothing", () => {
  const BUILD_URL = "https://teamcity.test/build/42";

  beforeEach(() => {
    vi.resetAllMocks();
    mocked.getMe.mockResolvedValue({ email: "me@x", role: "USER" });
    mocked.getRunConfig.mockRejectedValue(new Error("no config"));
    mocked.getValidationJobs.mockResolvedValue([
      {
        id: "build-1",
        pipelineRunId: "run-1",
        taskInstanceId: null,
        status: "SUCCESS",
        createdAt: "2026-08-01T00:00:00Z",
        updatedAt: "2026-08-01T00:00:00Z",
        errorMessage: null,
        webUrl: BUILD_URL,
      } as ValidationJob,
    ]);
    mocked.getBatchTaskPage.mockResolvedValue([]);
    mocked.getSearchRunTaskPage.mockResolvedValue([]);
    mocked.getSearchRunTaskStats.mockResolvedValue(tallies(0));
  });

  afterEach(cleanup);

  it.each([
    ["FINISHED", "finished"],
    ["FAILED", "failed"],
  ] as const)("explains a %s run and links its TeamCity build log", async (status, verb) => {
    mocked.getRun.mockResolvedValue({ ...searchRun(true), status });

    render(<RunDetail id="run-1" />);

    expect(await screen.findByText(new RegExp(`This run ${verb} without finding any tasks`))).toBeTruthy();
    expect(screen.getByRole("link", { name: "the TeamCity build log" }).getAttribute("href")).toBe(BUILD_URL);
    expect(screen.getByText(/filters may be too strict/)).toBeTruthy();
  });

  it("keeps the plain empty state while the run can still find tasks", async () => {
    mocked.getRun.mockResolvedValue({ ...searchRun(true), status: "RUNNING" });

    render(<RunDetail id="run-1" />);

    expect(await screen.findByText("This run hasn't found any tasks yet.")).toBeTruthy();
    expect(screen.queryByText(/without finding any tasks/)).toBeNull();
  });
});
