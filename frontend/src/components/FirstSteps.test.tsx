// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { AppProvider, type AppActions } from "../app/context";
import { setTokens } from "../lib/settings";
import { FirstSteps } from "./FirstSteps";

afterEach(() => {
  cleanup();
  setTokens({ githubToken: "", litellmToken: "", litellmBaseUrl: "" });
});

function renderWith(actions: Partial<AppActions> = {}) {
  const noop = () => {};
  render(
    <AppProvider
      value={{
        toast: noop,
        openLauncher: noop,
        openShare: noop,
        openHelp: noop,
        suspendLaunch: noop,
        pendingLaunch: null,
        resumeLaunch: noop,
        ...actions,
      }}
    >
      <FirstSteps />
    </AppProvider>,
  );
}

describe("FirstSteps", () => {
  it("ticks the token step once GitHub and LiteLLM key and URL are saved", () => {
    renderWith();
    expect(screen.getByLabelText("Step 1")).toBeTruthy();

    act(() => setTokens({ githubToken: "ghp_x" }));
    expect(screen.getByLabelText("Step 1")).toBeTruthy();

    act(() => setTokens({ litellmToken: "sk-x" }));
    expect(screen.getByLabelText("Step 1")).toBeTruthy();

    act(() => setTokens({ litellmBaseUrl: "https://llm.example.invalid" }));
    expect(screen.getByLabelText("Step 1, done")).toBeTruthy();
  });

  it("moves the primary button from Settings to the search once tokens are in", () => {
    renderWith();
    const settings = screen.getByRole("button", { name: "Open Settings" });
    const search = screen.getByRole("button", { name: "Start a search" });
    expect(settings.className).toContain("btn-primary");
    expect(search.className).not.toContain("btn-primary");

    act(() => setTokens({ githubToken: "ghp_x", litellmToken: "key", litellmBaseUrl: "https://llm.example.invalid" }));
    expect(settings.className).not.toContain("btn-primary");
    expect(search.className).toContain("btn-primary");
  });

  it("opens the launcher on a search run", () => {
    const openLauncher = vi.fn();
    renderWith({ openLauncher });
    fireEvent.click(screen.getByRole("button", { name: "Start a search" }));
    expect(openLauncher).toHaveBeenCalledWith({ type: "search" });
  });

  it("reopens the quick guide", () => {
    const openHelp = vi.fn();
    renderWith({ openHelp });
    fireEvent.click(screen.getByRole("button", { name: "Open the quick guide" }));
    expect(openHelp).toHaveBeenCalled();
  });
});
