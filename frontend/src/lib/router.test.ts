// @vitest-environment jsdom
import { act, cleanup, renderHook } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { navigate, pageToHash, useRoute, type Page } from "./router";

// `parse` is internal, so the hash-to-page mapping is exercised through the hook:
// the initial state is parsed on the first render, which means the hash has to be in
// place before renderHook.
function routeFor(hash: string): Page {
  window.location.hash = hash;
  return renderHook(() => useRoute()).result.current;
}

// jsdom queues its own hashchange asynchronously and does not reliably deliver it
// within a test, so every hash change a mounted hook must see is announced by hand.
function goTo(hash: string): void {
  act(() => {
    window.location.hash = hash;
    window.dispatchEvent(new HashChangeEvent("hashchange"));
  });
}

beforeEach(() => {
  window.location.hash = "";
});

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe("parsing the hash", () => {
  it.each([
    { hash: "", expected: { name: "runs" } as Page },
    { hash: "#/", expected: { name: "runs" } as Page },
    { hash: "#/runs", expected: { name: "runs" } as Page },
    { hash: "#/runs/run-42", expected: { name: "run", id: "run-42" } as Page },
    { hash: "#/presets", expected: { name: "presets" } as Page },
    { hash: "#/presets/new", expected: { name: "presetNew", builtIn: "default" } as Page },
    { hash: "#/presets/new/sample", expected: { name: "presetNew", builtIn: "sample" } as Page },
    { hash: "#/presets/cfg-7", expected: { name: "presetEdit", id: "cfg-7" } as Page },
    { hash: "#/datasets", expected: { name: "datasets" } as Page },
    { hash: "#/datasets/ds-1", expected: { name: "dataset", id: "ds-1" } as Page },
    { hash: "#/settings", expected: { name: "settings" } as Page },
  ])("shows the $expected.name page for '$hash'", ({ hash, expected }) => {
    expect(routeFor(hash)).toEqual(expected);
  });

  it.each(["#/nope", "#/nope/deeper", "#/runsy", "#/?tab=1"])(
    "falls back to the runs page for the unknown route '%s'",
    (hash) => {
      expect(routeFor(hash)).toEqual({ name: "runs" });
    },
  );

  it("tolerates extra and duplicated slashes", () => {
    expect(routeFor("#//runs//")).toEqual({ name: "runs" });
    expect(routeFor("#///")).toEqual({ name: "runs" });
    expect(routeFor("#//runs//run-42//")).toEqual({ name: "run", id: "run-42" });
  });

  it("decodes an id that had to be escaped to fit in the hash", () => {
    expect(routeFor("#/runs/a%2Fb")).toEqual({ name: "run", id: "a/b" });
    expect(routeFor("#/datasets/kotlin%20tasks")).toEqual({ name: "dataset", id: "kotlin tasks" });
  });

  // Parsing happens in useRoute's useState initializer, so throwing on a bad escape
  // would blank the page during render — and the hash that did it survives a reload,
  // so the page would stay blank. A link mangled in transit is enough to get here.
  describe("a malformed percent escape", () => {
    it.each([
      { hash: "#/runs/100%", expected: { name: "run", id: "100%" } as Page },
      { hash: "#/runs/%zz", expected: { name: "run", id: "%zz" } as Page },
      { hash: "#/runs/%e0%a4", expected: { name: "run", id: "%e0%a4" } as Page },
      { hash: "#/runs/%ed%a0%80", expected: { name: "run", id: "%ed%a0%80" } as Page },
      { hash: "#/presets/50%", expected: { name: "presetEdit", id: "50%" } as Page },
      { hash: "#/datasets/%", expected: { name: "dataset", id: "%" } as Page },
    ])("keeps '$hash' on its page with the segment as it stands", ({ hash, expected }) => {
      expect(() => routeFor(hash)).not.toThrow();
      expect(routeFor(hash)).toEqual(expected);
    });

    // Decoding is all or nothing per segment: one bad escape holds back the good
    // ones next to it, which is the price of not throwing.
    it("gives up on the whole segment rather than decoding the sound part of it", () => {
      expect(routeFor("#/runs/a%2Fb")).toEqual({ name: "run", id: "a/b" });
      expect(routeFor("#/runs/a%2Fb%")).toEqual({ name: "run", id: "a%2Fb%" });
    });
  });
});

describe("pageToHash", () => {
  it.each<Page>([
    { name: "runs" },
    { name: "run", id: "run 42/beta#1" },
    { name: "presets" },
    { name: "presetNew", builtIn: "default" },
    { name: "presetNew", builtIn: "sample" },
    { name: "presetEdit", id: "cfg/7?x=1" },
    { name: "datasets" },
    { name: "dataset", id: "ds 1%2F" },
    { name: "settings" },
  ])("survives a round trip through the hash for the $name page", (page) => {
    expect(routeFor(pageToHash(page))).toEqual(page);
  });

  it("links a new preset from the default one without naming it", () => {
    expect(pageToHash({ name: "presetNew", builtIn: "default" })).toBe("#/presets/new");
    expect(pageToHash({ name: "presetNew", builtIn: "sample" })).toBe("#/presets/new/sample");
  });
});

describe("useRoute", () => {
  it("re-parses when the hash changes after mount", () => {
    const { result } = renderHook(() => useRoute());
    expect(result.current).toEqual({ name: "runs" });

    goTo("#/runs/run-42");
    expect(result.current).toEqual({ name: "run", id: "run-42" });

    goTo("#/settings");
    expect(result.current).toEqual({ name: "settings" });

    goTo("#/presets/new");
    expect(result.current).toEqual({ name: "presetNew", builtIn: "default" });
  });

  // The listener calls parse() outside of render, where a throw would be swallowed
  // by the event dispatch: no crash, but setPage never runs and the route silently
  // stops following the URL.
  it("still moves when the hash it is sent to has a malformed escape", () => {
    const { result } = renderHook(() => useRoute());

    goTo("#/runs/100%");
    expect(result.current).toEqual({ name: "run", id: "100%" });

    goTo("#/settings");
    expect(result.current).toEqual({ name: "settings" });
  });

  it("stops listening once unmounted", () => {
    const { unmount } = renderHook(() => useRoute());
    unmount();

    // Spied only now: a warning from the mounted phase would say nothing about the
    // teardown this test is about.
    const consoleError = vi.spyOn(console, "error").mockImplementation(() => {});
    expect(() => goTo("#/settings")).not.toThrow();
    expect(consoleError).not.toHaveBeenCalled();
  });
});

describe("navigate", () => {
  it("puts the page's route in the hash", () => {
    navigate({ name: "dataset", id: "ds 1" });
    expect(window.location.hash).toBe("#/datasets/ds%201");
  });

  it("leaves the hash alone for the page already showing, sparing a history entry", () => {
    window.location.hash = "#/settings";
    const entries = window.history.length;

    navigate({ name: "settings" });

    expect(window.location.hash).toBe("#/settings");
    expect(window.history.length).toBe(entries);
  });

  it("rewrites a hash that means the same page but is spelled differently", () => {
    window.location.hash = "#//runs//";
    navigate({ name: "runs" });
    expect(window.location.hash).toBe("#/runs");
  });
});
