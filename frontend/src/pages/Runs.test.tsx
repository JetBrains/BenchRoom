// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { PipelineRun } from "../api/types";

vi.mock("../api/client", () => ({
  api: { listRuns: vi.fn(), getMe: vi.fn() },
}));
vi.mock("../app/context", () => ({ useApp: () => ({ toast: vi.fn() }) }));
vi.mock("../lib/runProgress", () => ({
  fetchRunProgress: vi.fn().mockResolvedValue(null),
  runProgressKey: (id: string) => `progress:${id}`,
}));

// The runs list is cached in the module and in sessionStorage, so each test clears both.
let Runs: typeof import("./Runs").Runs;
let mocked: ReturnType<typeof vi.mocked<typeof import("../api/client").api>>;

beforeEach(async () => {
  sessionStorage.clear();
  vi.resetModules();
  mocked = vi.mocked((await import("../api/client")).api);
  Runs = (await import("./Runs")).Runs;
  mocked.getMe.mockResolvedValue({ email: "me@x", role: "USER" });
});

afterEach(cleanup);

function run(id: string, ownerEmail: string): PipelineRun {
  return {
    id,
    collection: { id: `col-${id}`, tag: `dataset-${id}`, ownerEmail, createdAt: "", updatedAt: "" },
    parameters: {
      presetName: "p",
      searchParameters: { maxTasksToFind: 10 },
      validationParameters: null,
      specificRepoIdentifiers: [],
      specificPrNumbers: [],
      specificCommitHashes: [],
    },
    ownerEmail,
    createdAt: "2026-08-01T00:00:00Z",
    updatedAt: "2026-08-01T00:00:00Z",
    status: "FINISHED",
  } as PipelineRun;
}

describe("Runs scope switch", () => {
  it("is hidden when every run is the caller's own", async () => {
    mocked.listRuns.mockResolvedValue([run("a", "me@x")]);

    render(<Runs />);

    expect(await screen.findByText("dataset-a")).toBeTruthy();
    expect(screen.queryByText("Shared with me")).toBeNull();
    expect(screen.queryByText("My runs")).toBeNull();
  });

  it("offers the runs of others under Shared with me", async () => {
    mocked.listRuns.mockResolvedValue([run("a", "me@x"), run("b", "other@x")]);

    render(<Runs />);

    fireEvent.click(await screen.findByText("Shared with me"));
    expect(await screen.findByText("dataset-b")).toBeTruthy();
    expect(screen.queryByText("dataset-a")).toBeNull();
  });
});
