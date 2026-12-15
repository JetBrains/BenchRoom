// @vitest-environment jsdom
import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { AppProvider, type AppActions } from "../../app/context";
import { Header } from "./Header";

// theme.ts calls matchMedia on import, which jsdom does not implement.
vi.mock("../../lib/theme", () => ({ toggleTheme: () => {}, useTheme: () => "light" }));

afterEach(cleanup);

const noop = () => {};
const actions: AppActions = {
  toast: noop,
  openLauncher: noop,
  openShare: noop,
  openHelp: noop,
  suspendLaunch: noop,
  pendingLaunch: null,
  resumeLaunch: noop,
};

describe("Header", () => {
  it("links the brand to the home page from anywhere in the app", () => {
    render(
      <AppProvider value={actions}>
        <Header page={{ name: "presetEdit", id: "p1" }} />
      </AppProvider>,
    );
    expect(screen.getByRole("link", { name: /Benchroom/ }).getAttribute("href")).toBe("#/runs");
  });
});
