// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { api } from "../api/client";
import type { TaskInstanceSummary } from "../api/types";
import { MAX_TASKS_PER_RUN } from "../lib/validationBatching";
import { LISTED_TASKS, TaskPicker } from "./TaskPicker";

vi.mock("../api/client", () => ({
  api: { getCollectionValidationCandidates: vi.fn() },
}));

const mocked = vi.mocked(api);
const SAMPLE_REPO = "example-owner/sample-repo";

function task(id: string, repo = "owner/repo"): TaskInstanceSummary {
  return { instance_id: id, repo, change_id: "1", is_commit: false, status: "PENDING" };
}

afterEach(cleanup);

beforeEach(() => {
  mocked.getCollectionValidationCandidates.mockResolvedValue([task("a-1", SAMPLE_REPO), task("a-2", SAMPLE_REPO), task("k-1", "ktorio/ktor")]);
});

function renderPicker({ chosen = [], maxTasks = MAX_TASKS_PER_RUN }: { chosen?: string[]; maxTasks?: number } = {}) {
  const onDone = vi.fn();
  const onCancel = vi.fn();
  render(<TaskPicker collectionId="col-1" datasetName="mixed" chosen={chosen} maxTasks={maxTasks} onCancel={onCancel} onDone={onDone} />);
  return { onDone, onCancel };
}

describe("choosing the tasks to validate", () => {
  it("lists the dataset's tasks that a new run may take", async () => {
    renderPicker();

    expect(await screen.findByLabelText("a-1")).toBeTruthy();
    expect(screen.getByLabelText("k-1")).toBeTruthy();
    expect(mocked.getCollectionValidationCandidates).toHaveBeenCalledWith("col-1", LISTED_TASKS);
  });

  it("hands back the ticked tasks", async () => {
    const { onDone } = renderPicker();
    fireEvent.click(await screen.findByLabelText("a-1"));
    fireEvent.click(screen.getByLabelText("k-1"));

    fireEvent.click(screen.getByRole("button", { name: "Done" }));

    expect(onDone).toHaveBeenCalledWith(["a-1", "k-1"]);
  });

  it("selects only the tasks the filter shows", async () => {
    const { onDone } = renderPicker();
    fireEvent.change(await screen.findByPlaceholderText("Filter by task or repository"), { target: { value: "SAMPLE-REPO" } });

    fireEvent.click(screen.getByRole("button", { name: "Select these 2" }));
    fireEvent.click(screen.getByRole("button", { name: "Done" }));

    expect(screen.queryByLabelText("k-1")).toBeNull();
    expect(onDone).toHaveBeenCalledWith(["a-1", "a-2"]);
  });

  it("keeps the earlier choice, without a task another run took since", async () => {
    const { onDone } = renderPicker({ chosen: ["a-2", "taken-meanwhile"] });

    expect((await screen.findByLabelText<HTMLInputElement>("a-2")).checked).toBe(true);
    fireEvent.click(screen.getByRole("button", { name: "Done" }));

    expect(onDone).toHaveBeenCalledWith(["a-2"]);
  });

  it("does not hand back more tasks than one run validates", async () => {
    renderPicker({ maxTasks: 2 });

    fireEvent.click(await screen.findByRole("button", { name: "Select all 3" }));

    expect(screen.getByText("A run with these settings validates at most 2 tasks.")).toBeTruthy();
    expect(screen.getByRole<HTMLButtonElement>("button", { name: "Done" }).disabled).toBe(true);
  });

  it("leaves the choice as it was when cancelled", async () => {
    const { onDone, onCancel } = renderPicker();
    fireEvent.click(await screen.findByLabelText("a-1"));

    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));

    expect(onCancel).toHaveBeenCalled();
    expect(onDone).not.toHaveBeenCalled();
  });

  it("says so when every pending task is in a run that is still going", async () => {
    mocked.getCollectionValidationCandidates.mockResolvedValue([]);
    renderPicker();

    expect(await screen.findByText(/every pending one is in a run that is still going/)).toBeTruthy();
  });
});
