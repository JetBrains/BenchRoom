// @vitest-environment jsdom
import { act, cleanup, renderHook } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

type ThemeModule = typeof import("./theme");

const STORE_KEY = "benchroom.theme";

// theme.ts does its work while being imported: it reads storage, asks matchMedia for
// the OS setting, subscribes to it and writes the attribute. jsdom implements no
// matchMedia at all, so a fake has to exist before the module is loaded — hence the
// resetModules + dynamic import in every test instead of a top-level import.
let prefersDark = false;
let changeHandlers: Array<(event: Event) => void> = [];

async function load(options: { prefersDark: boolean }): Promise<ThemeModule> {
  prefersDark = options.prefersDark;
  changeHandlers = [];
  const mediaQueryList = {
    get matches(): boolean {
      return prefersDark;
    },
    media: "(prefers-color-scheme: dark)",
    onchange: null,
    addEventListener: (type: string, handler: (event: Event) => void): void => {
      if (type === "change") changeHandlers.push(handler);
    },
    removeEventListener: (_type: string, handler: (event: Event) => void): void => {
      changeHandlers = changeHandlers.filter((registered) => registered !== handler);
    },
    addListener: (): void => {},
    removeListener: (): void => {},
    dispatchEvent: (): boolean => false,
  };
  window.matchMedia = () => mediaQueryList as unknown as MediaQueryList;

  vi.resetModules();
  return import("./theme");
}

function switchSystemTo(dark: boolean): void {
  prefersDark = dark;
  act(() => {
    changeHandlers.forEach((handler) => handler(new Event("change")));
  });
}

function paintedTheme(): string | undefined {
  return document.documentElement.dataset.theme;
}

beforeEach(() => {
  localStorage.clear();
  document.documentElement.removeAttribute("data-theme");
});

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe("the theme a session starts with", () => {
  it("takes dark from the OS when the user has never chosen", async () => {
    const theme = await load({ prefersDark: true });
    expect(renderHook(() => theme.useTheme()).result.current).toBe("dark");
  });

  it("takes light from the OS when the user has never chosen", async () => {
    const theme = await load({ prefersDark: false });
    expect(renderHook(() => theme.useTheme()).result.current).toBe("light");
  });

  it("prefers a stored light choice over a dark OS setting", async () => {
    localStorage.setItem(STORE_KEY, "light");
    const theme = await load({ prefersDark: true });
    expect(renderHook(() => theme.useTheme()).result.current).toBe("light");
  });

  it("prefers a stored dark choice over a light OS setting", async () => {
    localStorage.setItem(STORE_KEY, "dark");
    const theme = await load({ prefersDark: false });
    expect(renderHook(() => theme.useTheme()).result.current).toBe("dark");
  });

  it("ignores a stored value that is not a theme and asks the OS instead", async () => {
    localStorage.setItem(STORE_KEY, "chartreuse");
    const theme = await load({ prefersDark: true });
    expect(renderHook(() => theme.useTheme()).result.current).toBe("dark");
    expect(paintedTheme()).toBe("dark");
  });

  it("paints <html> on import, so the first render is already the right theme", async () => {
    expect(paintedTheme()).toBeUndefined();
    await load({ prefersDark: true });
    expect(paintedTheme()).toBe("dark");
  });
});

describe("toggleTheme", () => {
  it("flips the theme, repaints, remembers the choice and tells subscribers", async () => {
    const theme = await load({ prefersDark: false });
    const { result } = renderHook(() => theme.useTheme());

    act(() => theme.toggleTheme());
    expect(result.current).toBe("dark");
    expect(paintedTheme()).toBe("dark");
    expect(localStorage.getItem(STORE_KEY)).toBe("dark");

    act(() => theme.toggleTheme());
    expect(result.current).toBe("light");
    expect(paintedTheme()).toBe("light");
    expect(localStorage.getItem(STORE_KEY)).toBe("light");
  });

  it("keeps the flip for the session when storage refuses the write", async () => {
    const theme = await load({ prefersDark: false });
    const { result } = renderHook(() => theme.useTheme());
    vi.spyOn(localStorage, "setItem").mockImplementation(() => {
      throw new Error("quota exceeded");
    });

    expect(() => act(() => theme.toggleTheme())).not.toThrow();
    expect(result.current).toBe("dark");
    expect(paintedTheme()).toBe("dark");
  });
});

describe("following the OS", () => {
  it("keeps following the OS while the user has not picked a side", async () => {
    const theme = await load({ prefersDark: false });
    const { result } = renderHook(() => theme.useTheme());

    switchSystemTo(true);
    expect(result.current).toBe("dark");
    expect(paintedTheme()).toBe("dark");

    switchSystemTo(false);
    expect(result.current).toBe("light");
    expect(paintedTheme()).toBe("light");
  });

  it("does not remember a theme it only picked up from the OS", async () => {
    const theme = await load({ prefersDark: false });
    renderHook(() => theme.useTheme());

    switchSystemTo(true);
    expect(localStorage.getItem(STORE_KEY)).toBeNull();
  });

  it("stops following the OS once the user has picked a side", async () => {
    const theme = await load({ prefersDark: false });
    const { result } = renderHook(() => theme.useTheme());
    act(() => theme.toggleTheme());

    switchSystemTo(true);
    switchSystemTo(false);

    expect(result.current).toBe("dark");
    expect(paintedTheme()).toBe("dark");
  });
});
