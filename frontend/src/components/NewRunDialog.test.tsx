// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError, api } from "../api/client";
import type { BuiltInPreset, Collection, PipelineRun, Preset, StartRunResponse, TaskInstanceSummary } from "../api/types";
import { setTokens } from "../lib/settings";
import { MAX_TASKS_PER_RUN } from "../lib/validationBatching";
import { NewRunDialog } from "./NewRunDialog";

vi.mock("../api/client", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../api/client")>();
  return {
    ApiError: actual.ApiError,
    TOKEN_CHECK_FAILED: actual.TOKEN_CHECK_FAILED,
    api: {
      listPresets: vi.fn(),
      listBuiltInPresets: vi.fn(),
      listCollections: vi.fn(),
      listRuns: vi.fn(),
      getRunConfig: vi.fn(),
      getMe: vi.fn(),
      getCollectionTaskStats: vi.fn(),
      getCollectionValidationCandidates: vi.fn(),
      startValidation: vi.fn(),
    },
  };
});

const { toast } = vi.hoisted(() => ({ toast: vi.fn() }));
vi.mock("../app/context", () => ({ useApp: () => ({ toast, suspendLaunch: vi.fn() }) }));

const mocked = vi.mocked(api);

const STORED: Preset = {
  id: "cfg-1",
  name: "kotlin-nightly",
  description: null,
  ownerEmail: "me@x",
  createdAt: "",
  updatedAt: "",
};

const DEFAULT: BuiltInPreset = {
  name: "default",
  description: "The default settings, all of them editable",
  executionValidation: { agent_profile: "STANDARD", cache_housekeeping: { enabled: false } },
  docker: { image: { dockerfile_directory: "docker/jvm/" } },
  specificRepoIdentifiers: [],
};


const DATASETS: Collection[] = [
  { id: "col-1", tag: "mixed", ownerEmail: "me@x", createdAt: "", updatedAt: "" },
  { id: "col-2", tag: "other", ownerEmail: "me@x", createdAt: "", updatedAt: "" },
];

const RUN: StartRunResponse = { pipelineRunId: "run-1", collectionId: "col-1", launchedBuildIds: [], batchIds: [], failedBuildConfigIds: [], message: null };

const RUN_ON_OTHER: PipelineRun = {
  id: "run-on-other",
  collection: DATASETS[1],
  parameters: {
    presetName: "default",
    searchParameters: null,
    validationParameters: { maxTasksToValidate: 2, maxParallelTeamCityBuilds: 1 },
    specificCommitHashes: [],
    specificPrNumbers: [],
    specificRepoIdentifiers: [],
  },
  ownerEmail: "me@x",
  createdAt: "",
  updatedAt: "",
};

function task(id: string, repo: string): TaskInstanceSummary {
  return { instance_id: id, repo, change_id: "1", is_commit: false, status: "PENDING" };
}

const MORE_TASKS_THAN_A_STANDARD_RUN = Array.from({ length: MAX_TASKS_PER_RUN + 1 }, (_, i) => task(`task-${i}`, "apache/dubbo"));

afterEach(cleanup);

beforeEach(() => {
  vi.clearAllMocks();
  setTokens({ litellmToken: "llm-key", litellmBaseUrl: "https://llm.example.invalid" });
  mocked.listPresets.mockResolvedValue([STORED]);
  mocked.listBuiltInPresets.mockResolvedValue([DEFAULT]);
  mocked.listCollections.mockResolvedValue(DATASETS);
  mocked.listRuns.mockResolvedValue([]);
  mocked.getMe.mockResolvedValue({ email: "me@x" } as Awaited<ReturnType<typeof api.getMe>>);
  mocked.getCollectionTaskStats.mockResolvedValue({ total: 3, pending: 3, running: 0, success: 0, failed: 0, projects: 2 });
  mocked.getCollectionValidationCandidates.mockResolvedValue([task("a-1", "apache/dubbo"), task("a-2", "apache/dubbo"), task("k-1", "ktorio/ktor")]);
  mocked.startValidation.mockResolvedValue(RUN);
});

async function openSettingsMenu() {
  fireEvent.click(await screen.findByRole("button", { name: /^default\s*▾$/ }));
}



describe("with no stored preset named default to start from", () => {
  it("starts from the built-in default preset, not from another stored one", async () => {
    render(<NewRunDialog init={{ type: "validation" }} onClose={vi.fn()} />);

    expect(await screen.findByText("Settings from default")).toBeTruthy();
    expect(screen.getByRole("button", { name: /^default\s*▾$/ })).toBeTruthy();
  });

  it("says so when the default preset could not be loaded either", async () => {
    mocked.listPresets.mockResolvedValue([]);
    mocked.listBuiltInPresets.mockRejectedValue(new Error("down"));
    render(<NewRunDialog init={{ type: "validation" }} onClose={vi.fn()} />);

    expect(await screen.findByText("Couldn't load the default settings.")).toBeTruthy();
  });
});

describe("loading settings from a built-in preset", () => {
  it("lists the built-in presets above the stored ones", async () => {
    render(<NewRunDialog init={{ type: "validation" }} onClose={vi.fn()} />);
    await openSettingsMenu();

    const labels = screen.getAllByText(/^Load settings from/).map((e) => e.textContent);
    expect(labels).toEqual(["Load settings from built-in presets", "Load settings from preset"]);
  });

  it("shows the built-in default preset's whole description on hover", async () => {
    render(<NewRunDialog init={{ type: "validation" }} onClose={vi.fn()} />);
    await openSettingsMenu();

    expect(screen.getByTitle("The default settings, all of them editable")).toBeTruthy();
  });

  it("fills the run from it and labels the run with its name", async () => {
    render(<NewRunDialog init={{ type: "validation" }} onClose={vi.fn()} />);
    await openSettingsMenu();

    fireEvent.click(screen.getByTitle("The default settings, all of them editable"));

    expect(screen.getByRole("button", { name: /^default\s*▾$/ })).toBeTruthy();
    expect(screen.getByText("Settings from default")).toBeTruthy();
  });
});


async function openValidationOf(datasetTag: string) {
  const onClose = vi.fn();
  render(<NewRunDialog init={{ type: "validation" }} onClose={onClose} />);
  const field = await screen.findByPlaceholderText("Type to filter…");
  fireEvent.focus(field);
  fireEvent.change(field, { target: { value: datasetTag } });
  fireEvent.keyDown(field, { key: "Enter" });
  return onClose;
}

// The picker opens inside the run dialog, which has buttons of the same names.
async function picker() {
  return within((await screen.findByText(/^Choose tasks to validate/)).closest<HTMLElement>("[role=dialog]")!);
}

async function chooseTasks(...ids: string[]) {
  fireEvent.click(screen.getByRole("button", { name: "Chosen tasks" }));
  const opened = await picker();
  for (const id of ids) fireEvent.click(await opened.findByLabelText(id));
  fireEvent.click(opened.getByRole("button", { name: "Done" }));
}

const startButton = () => screen.getByRole<HTMLButtonElement>("button", { name: /Start validation/ });

describe("a validation run over chosen tasks", () => {
  it("is started with the tasks ticked, and the dialog closes", async () => {
    const onClose = await openValidationOf("mixed");

    await chooseTasks("a-1", "k-1");
    expect(screen.getByText("2 chosen")).toBeTruthy();
    fireEvent.click(startButton());

    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(mocked.startValidation).toHaveBeenCalledWith(
      expect.objectContaining({ collectionId: "col-1", tasks: { type: "chosen", taskInstanceIds: ["a-1", "k-1"] } }),
    );
  });

  it("cannot start before a task is chosen", async () => {
    await openValidationOf("mixed");

    fireEvent.click(screen.getByRole("button", { name: "Chosen tasks" }));
    fireEvent.click((await picker()).getByRole("button", { name: "Cancel" }));

    expect(screen.getByText("Choose the tasks to validate.")).toBeTruthy();
    expect(startButton().disabled).toBe(true);
  });

  it("cannot take more tasks than the standard run limit", async () => {
    mocked.getCollectionTaskStats.mockResolvedValue({ total: MAX_TASKS_PER_RUN + 1, pending: MAX_TASKS_PER_RUN + 1, running: 0, success: 0, failed: 0, projects: 1 });
    mocked.getCollectionValidationCandidates.mockResolvedValue(MORE_TASKS_THAN_A_STANDARD_RUN);
    await openValidationOf("mixed");

    fireEvent.click(screen.getByRole("button", { name: "Chosen tasks" }));
    const opened = await picker();
    fireEvent.click(await opened.findByRole("button", { name: /^Select all/ }));

    expect(opened.getByRole<HTMLButtonElement>("button", { name: "Done" }).disabled).toBe(true);
  });


  it("keeps the dialog open to choose again when none of them was left", async () => {
    mocked.startValidation.mockRejectedValue(new ApiError(409, "None of the 1 chosen tasks is waiting for validation any more"));
    const onClose = await openValidationOf("mixed");
    await chooseTasks("a-1");

    fireEvent.click(startButton());

    expect(await screen.findByText("None of the 1 chosen tasks is waiting for validation any more")).toBeTruthy();
    expect(onClose).not.toHaveBeenCalled();
    expect(screen.getByText("0 chosen")).toBeTruthy();
  });

  it("drops the chosen tasks when the settings of a run on another dataset are loaded", async () => {
    mocked.listRuns.mockResolvedValue([RUN_ON_OTHER]);
    mocked.getRunConfig.mockRejectedValue(new Error("no config"));
    await openValidationOf("mixed");
    await chooseTasks("a-1");

    fireEvent.click(screen.getByRole("button", { name: /Custom settings/ }));
    fireEvent.click(screen.getByRole("button", { name: /run-on-oth/ }));

    await waitFor(() => expect(screen.getByDisplayValue("other")).toBeTruthy());
    expect(screen.queryByText("1 chosen")).toBeNull();
    fireEvent.click(startButton());
    await waitFor(() =>
      expect(mocked.startValidation).toHaveBeenCalledWith(
        expect.objectContaining({ collectionId: "col-2", tasks: expect.objectContaining({ type: "first_pending" }) }),
      ),
    );
  });

  it("drops the chosen tasks when the dataset is changed while the run type is search", async () => {
    await openValidationOf("mixed");
    await chooseTasks("a-1");

    fireEvent.click(screen.getByRole("button", { name: "Search" }));
    fireEvent.change(screen.getByPlaceholderText("Name this dataset"), { target: { value: "fresh" } });
    fireEvent.click(screen.getByRole("button", { name: "Validation" }));

    expect(screen.getByText("0 chosen")).toBeTruthy();
  });

  it("drops the chosen tasks when another dataset is picked", async () => {
    await openValidationOf("mixed");
    await chooseTasks("a-1");

    const field = screen.getByPlaceholderText("Type to filter…");
    fireEvent.focus(field);
    fireEvent.change(field, { target: { value: "other" } });
    fireEvent.keyDown(field, { key: "Enter" });

    expect(screen.getByText("0 chosen")).toBeTruthy();
  });
});

describe("the parallel builds slider", () => {
  const slider = () => screen.queryByText("Parallel TeamCity builds");

  it("is hidden until a dataset is picked", async () => {
    render(<NewRunDialog init={{ type: "validation" }} onClose={vi.fn()} />);
    await screen.findByPlaceholderText("Type to filter…");

    expect(slider()).toBeNull();
  });

  it("is hidden until a task is chosen", async () => {
    await openValidationOf("mixed");
    fireEvent.click(screen.getByRole("button", { name: "Chosen tasks" }));
    fireEvent.click((await picker()).getByRole("button", { name: "Cancel" }));

    expect(slider()).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: /Choose tasks/ }));
    fireEvent.click(await (await picker()).findByLabelText("a-1"));
    fireEvent.click((await picker()).getByRole("button", { name: "Done" }));

    expect(slider()).toBeTruthy();
  });

  it("is hidden while the dataset has no pending task", async () => {
    mocked.getCollectionTaskStats.mockResolvedValue({ total: 3, pending: 0, running: 0, success: 3, failed: 0, projects: 2 });
    await openValidationOf("mixed");

    await waitFor(() => expect(screen.getByText("That dataset has no pending tasks left to validate.")).toBeTruthy());
    expect(slider()).toBeNull();
  });
});

describe("a validation run over the first pending tasks", () => {
  it("is started with a count, as before", async () => {
    const onClose = await openValidationOf("mixed");
    await waitFor(() => expect(mocked.getCollectionTaskStats).toHaveBeenCalledWith("col-1"));

    fireEvent.click(startButton());

    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(mocked.startValidation).toHaveBeenCalledWith(
      expect.objectContaining({ collectionId: "col-1", tasks: { type: "first_pending", count: expect.any(Number) } }),
    );
  });
});
