// @vitest-environment jsdom
import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { api } from "../api/client";
import type { BuiltInPreset } from "../api/types";
import { PresetEditor } from "./PresetEditor";

vi.mock("../api/client", () => ({
  api: {
    listPresets: vi.fn(),
    listBuiltInPresets: vi.fn(),
  },
}));

vi.mock("../app/context", () => ({ useApp: () => ({ toast: vi.fn() }) }));

const mocked = vi.mocked(api);

const DEFAULT: BuiltInPreset = {
  name: "default",
  description: "The default settings, all of them editable",
  docker: { image: { dockerfile_directory: "docker/jvm/" } },
  specificRepoIdentifiers: [],
};

const SAMPLE: BuiltInPreset = {
  name: "sample",
  description: "An example built-in preset",
  executionValidation: { agent_profile: "SAMPLE" },
  docker: { repository_in_image: true, image: { dockerfile_directory: "docker/python/" } },
  specificRepoIdentifiers: ["example/project"],
};

afterEach(cleanup);

beforeEach(() => {
  mocked.listPresets.mockResolvedValue([]);
  mocked.listBuiltInPresets.mockResolvedValue([DEFAULT, SAMPLE]);
});

describe("a new preset from a built-in preset", () => {
  it("starts from the built-in preset's settings and leaves the name to the user", async () => {
    render(<PresetEditor builtIn="sample" />);

    expect(await screen.findByRole("heading", { name: "New sample preset" })).toBeTruthy();
    expect(screen.getByDisplayValue("An example built-in preset")).toBeTruthy();
    expect(screen.getByDisplayValue("docker/python/")).toBeTruthy();
    expect(screen.queryByText("From the preset files")).toBeNull();
    expect(screen.queryByDisplayValue("sample")).toBeNull();
  });

  it("starts from the default preset when it is the one chosen", async () => {
    render(<PresetEditor builtIn="default" />);

    expect(await screen.findByRole("heading", { name: "New preset" })).toBeTruthy();
    expect(screen.getByDisplayValue("docker/jvm/")).toBeTruthy();
  });

  it("says so when the built-in preset does not exist", async () => {
    render(<PresetEditor builtIn="nope" />);

    expect(await screen.findByText("Built-in preset not found.")).toBeTruthy();
  });
});
