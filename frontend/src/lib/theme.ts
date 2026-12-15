import { useSyncExternalStore } from "react";

// Light/dark selection. The choice is remembered per browser; until the user
// makes one, the OS setting decides and keeps deciding (so switching the system
// theme follows through). Applying the attribute happens at import time, before
// React renders, so the first paint is already the right theme.

export type Theme = "light" | "dark";

const STORE_KEY = "benchroom.theme";
const listeners = new Set<() => void>();

const media = typeof window !== "undefined" ? window.matchMedia("(prefers-color-scheme: dark)") : null;

function stored(): Theme | null {
  try {
    const raw = localStorage.getItem(STORE_KEY);
    return raw === "light" || raw === "dark" ? raw : null;
  } catch {
    return null;
  }
}

function systemTheme(): Theme {
  return media?.matches ? "dark" : "light";
}

let current: Theme = stored() ?? systemTheme();

function apply(theme: Theme): void {
  document.documentElement.dataset.theme = theme;
}

function set(theme: Theme, remember: boolean): void {
  current = theme;
  if (remember) {
    try {
      localStorage.setItem(STORE_KEY, theme);
    } catch {
      // Disabled storage: the choice holds for this session only.
    }
  }
  apply(theme);
  listeners.forEach((cb) => cb());
}

// Only follow the OS while the user hasn't picked a side.
media?.addEventListener("change", () => {
  if (!stored()) set(systemTheme(), false);
});

apply(current);

export function useTheme(): Theme {
  return useSyncExternalStore(
    (cb) => {
      listeners.add(cb);
      return () => listeners.delete(cb);
    },
    () => current,
    () => current,
  );
}

export function toggleTheme(): void {
  set(current === "dark" ? "light" : "dark", true);
}
