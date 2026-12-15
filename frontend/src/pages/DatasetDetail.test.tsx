// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { api } from "../api/client";
import type { TaskInstanceStats } from "../api/types";
import { startDownload } from "../lib/download";
import { DatasetDetail } from "./DatasetDetail";

vi.mock("../api/client", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../api/client")>();
  return {
    api: {
      ...actual.api,
      getCollectionTaskPage: vi.fn(),
      getCollectionTaskStats: vi.fn(),
      getCollection: vi.fn(),
      getMe: vi.fn(),
      listRuns: vi.fn(),
      checkHarborExport: vi.fn(),
    },
  };
});

vi.mock("../lib/download", () => ({ startDownload: vi.fn() }));

const toast = vi.fn();
vi.mock("../app/context", () => ({ useApp: () => ({ toast, openShare: vi.fn() }) }));

const mocked = vi.mocked(api);

function tallies(success: number): TaskInstanceStats {
  return { total: success + 2, pending: 2, running: 0, success, failed: 0, projects: 1 };
}

async function renderDataset(accepted = 3) {
  mocked.getCollectionTaskStats.mockResolvedValue(tallies(accepted));
  render(<DatasetDetail id="col-1" />);
  await screen.findByText("Projects");
}

/** Opens the Download menu and returns the item for one format. */
function pickable(format: "Harbor" | "JSON" | "JSON raw data"): HTMLButtonElement {
  if (!screen.queryByRole("button", { name: format })) {
    fireEvent.click(screen.getByRole("button", { name: "Download" }));
  }
  return screen.getByRole("button", { name: format });
}

describe("DatasetDetail downloads", () => {
  beforeEach(() => {
    vi.resetAllMocks();
    mocked.getCollectionTaskPage.mockResolvedValue([]);
    mocked.getCollection.mockResolvedValue({ id: "col-1", tag: "my-dataset", ownerEmail: "me@x", createdAt: "", updatedAt: "" });
    mocked.getMe.mockResolvedValue({ email: "me@x", role: "USER" });
    mocked.listRuns.mockResolvedValue([]);
  });

  afterEach(cleanup);

  it("downloads the Harbor archive once every accepted task converts", async () => {
    mocked.checkHarborExport.mockResolvedValue({ unconvertible: [] });
    await renderDataset();

    fireEvent.click(pickable("Harbor"));

    await waitFor(() => expect(startDownload).toHaveBeenCalledWith(api.harborDownloadUrl("col-1")));
    expect(toast).not.toHaveBeenCalled();
  });

  const twoUnconvertible = [
    { instanceId: "org__repo-1", reason: "No execution command for the test suites [FooTest]" },
    { instanceId: "org__repo-2", reason: "The task has no environment (Dockerfile)" },
  ];

  it("downloads the tasks that convert and says which ones it leaves out", async () => {
    mocked.checkHarborExport.mockResolvedValue({ unconvertible: twoUnconvertible });
    await renderDataset(3);

    fireEvent.click(pickable("Harbor"));

    await waitFor(() => expect(startDownload).toHaveBeenCalledWith(api.harborDownloadUrl("col-1")));
    expect(toast).toHaveBeenCalledTimes(1);
    const [message, kind, action] = toast.mock.calls[0];
    expect(message).toContain("leaves out 2 of the 3 accepted tasks");
    expect(message).toContain("org__repo-1");
    expect(message).toContain("No execution command for the test suites [FooTest]");
    expect(message).toContain("and 1 more");
    expect(kind).toBe("warn");

    action.onClick();
    expect(startDownload).toHaveBeenLastCalledWith(api.datasetDownloadUrl("col-1", "SUCCESS"));
  });

  it("offers the JSON instead of an empty archive when no accepted task converts", async () => {
    mocked.checkHarborExport.mockResolvedValue({ unconvertible: twoUnconvertible });
    await renderDataset(2);

    fireEvent.click(pickable("Harbor"));

    await waitFor(() => expect(toast).toHaveBeenCalledTimes(1));
    const [message, kind, action] = toast.mock.calls[0];
    expect(message).toContain("org__repo-1");
    expect(message).toContain("Only JSON is available");
    expect(kind).toBe("warn");
    expect(startDownload).not.toHaveBeenCalled();

    action.onClick();
    expect(startDownload).toHaveBeenCalledWith(api.datasetDownloadUrl("col-1", "SUCCESS"));
  });

  it("downloads nothing until a format is picked, and explains each one", async () => {
    await renderDataset(3);

    fireEvent.click(screen.getByRole("button", { name: "Download" }));

    expect(startDownload).not.toHaveBeenCalled();
    screen.getByRole("button", { name: "Harbor", description: /3 accepted tasks as a zip of Harbor task directories/ });
    screen.getByRole("button", { name: "JSON", description: /Only the 3 accepted tasks/ });
    screen.getByRole("button", { name: "JSON raw data", description: /Every one of the 5 tasks/ });
  });

  it("JSON downloads only the accepted tasks", async () => {
    await renderDataset();

    fireEvent.click(pickable("JSON"));

    expect(startDownload).toHaveBeenCalledWith(api.datasetDownloadUrl("col-1", "SUCCESS"));
  });

  it("JSON raw data downloads every task", async () => {
    await renderDataset();

    fireEvent.click(pickable("JSON raw data"));

    expect(startDownload).toHaveBeenCalledWith(api.datasetDownloadUrl("col-1"));
  });

  it("closes the menu once a format is picked", async () => {
    await renderDataset();

    fireEvent.click(pickable("JSON"));

    expect(screen.queryByRole("button", { name: "Harbor" })).toBeNull();
  });

  it("closes the menu on Escape without downloading", async () => {
    await renderDataset();

    fireEvent.keyDown(pickable("Harbor"), { key: "Escape" });

    expect(screen.queryByRole("button", { name: "Harbor" })).toBeNull();
    expect(startDownload).not.toHaveBeenCalled();
  });

  it("offers no Harbor download while nothing is accepted, and says why", async () => {
    await renderDataset(0);

    const harbor = pickable("Harbor");

    expect(harbor.disabled).toBe(true);
    screen.getByRole("button", { name: "Harbor", description: /No accepted tasks yet/ });
  });
});
