// @vitest-environment jsdom
import { act, cleanup, renderHook } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

// Every store caches its value on first read, so each test gets a fresh module
// registry — otherwise one test's writes would seed the next one's defaults.
type Settings = typeof import("./settings");
let settings: Settings;

beforeEach(async () => {
  localStorage.clear();
  vi.resetModules();
  settings = await import("./settings");
});

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

function stored(key: string): unknown {
  return JSON.parse(localStorage.getItem(key) ?? "null");
}

describe("token store", () => {
  it("starts empty", () => {
    expect(settings.getTokens()).toEqual(settings.EMPTY_TOKENS);
  });

  it("patches one field without clearing the others", () => {
    settings.setTokens({ githubToken: "gh-token" });
    settings.setTokens({ litellmToken: "sk-lite" });
    expect(settings.getTokens()).toMatchObject({ githubToken: "gh-token", litellmToken: "sk-lite" });
  });

  it("persists to localStorage", () => {
    settings.setTokens({ litellmToken: "sk-lite" });
    expect(stored("benchroom.tokens")).toMatchObject({ litellmToken: "sk-lite" });
  });

  // A stored blob written before a field existed must not come back as undefined.
  it("merges what was stored over the current defaults", async () => {
    localStorage.setItem("benchroom.tokens", JSON.stringify({ litellmToken: "sk-lite" }));
    vi.resetModules();
    settings = await import("./settings");
    expect(settings.getTokens()).toEqual({ ...settings.EMPTY_TOKENS, litellmToken: "sk-lite" });
  });

  it("falls back to the defaults when the stored value is corrupt", async () => {
    localStorage.setItem("benchroom.tokens", "{not json");
    vi.resetModules();
    settings = await import("./settings");
    expect(settings.getTokens()).toEqual(settings.EMPTY_TOKENS);
  });

  it("keeps the value for the session when storage refuses the write", () => {
    vi.spyOn(localStorage, "setItem").mockImplementation(() => {
      throw new Error("quota exceeded");
    });
    expect(() => settings.setTokens({ litellmToken: "sk-lite" })).not.toThrow();
    expect(settings.getTokens().litellmToken).toBe("sk-lite");
  });

  it("re-renders a subscribed component when a token changes", () => {
    const { result } = renderHook(() => settings.useTokens());
    expect(result.current.litellmToken).toBe("");
    act(() => settings.setTokens({ litellmToken: "sk-lite" }));
    expect(result.current.litellmToken).toBe("sk-lite");
  });
});

describe("tokensForRequest", () => {
  it("is undefined when nothing is set, so a local run can use the orchestrator's env", () => {
    expect(settings.tokensForRequest()).toBeUndefined();
  });

  it("is undefined when only the non-secret LiteLLM endpoint is set", () => {
    settings.setTokens({ litellmBaseUrl: "https://llm.example.invalid" });
    expect(settings.tokensForRequest()).toBeUndefined();
  });

  it("sends everything once any one secret is set", () => {
    settings.setTokens({ litellmToken: "sk-lite" });
    expect(settings.tokensForRequest()).toEqual({ ...settings.EMPTY_TOKENS, litellmToken: "sk-lite" });
  });

  it.each(["githubToken", "litellmToken", "youtrackToken", "jiraToken"] as const)(
    "counts %s as a secret",
    (field) => {
      settings.setTokens({ [field]: "value" });
      expect(settings.tokensForRequest()).toBeDefined();
    },
  );

  it("drops unsupported fields a browser still holds from before they were removed", async () => {
    localStorage.setItem("benchroom.tokens", JSON.stringify({ legacyProviderToken: "old-token", garPrivateKey: "old-key" }));
    vi.resetModules();
    settings = await import("./settings");
    expect(settings.tokensForRequest()).toBeUndefined();
  });

  it("does not send a removed field as the only secret", async () => {
    localStorage.setItem("benchroom.tokens", JSON.stringify({ garPrivateKey: "old-key" }));
    vi.resetModules();
    settings = await import("./settings");
    expect(settings.tokensForRequest()).toBeUndefined();
  });

  it("hands out a copy, so a caller cannot mutate the store", () => {
    settings.setTokens({ litellmToken: "sk-lite" });
    const request = settings.tokensForRequest()!;
    request.litellmToken = "tampered";
    expect(settings.getTokens().litellmToken).toBe("sk-lite");
  });
});

describe("preset tags", () => {
  it("has no tags for a preset nobody tagged", () => {
    expect(settings.getPresetTags("cfg-1")).toEqual([]);
  });

  it("keeps tags per preset", () => {
    settings.setPresetTags("cfg-1", ["kotlin", "nightly"]);
    settings.setPresetTags("cfg-2", ["python"]);
    expect(settings.getPresetTags("cfg-1")).toEqual(["kotlin", "nightly"]);
    expect(settings.getPresetTags("cfg-2")).toEqual(["python"]);
  });

  it("replaces a preset's tags rather than merging them", () => {
    settings.setPresetTags("cfg-1", ["kotlin"]);
    settings.setPresetTags("cfg-1", []);
    expect(settings.getPresetTags("cfg-1")).toEqual([]);
  });
});

describe("run defaults", () => {
  it("seeds the launcher with the small deliberate defaults", () => {
    expect(settings.getRunDefaults("cfg-1")).toEqual(settings.DEFAULT_RUN_DEFAULTS);
  });

  // A default outside its field's range renders as a value the user can't retype
  // and the backend may refuse, so the two have to be raised together.
  it("keeps every default inside the range of the field it seeds", async () => {
    const { LIMITS } = await import("./limits");
    const d = settings.DEFAULT_RUN_DEFAULTS;
    const pairs: [number, { min: number; max: number }][] = [
      [d.maxTasksToFind, LIMITS.maxTasksToFind],
      [d.maxTasksToValidate ?? 0, LIMITS.maxTasksToValidate],
    ];
    for (const [value, range] of pairs) {
      expect(value).toBeGreaterThanOrEqual(range.min);
      expect(value).toBeLessThanOrEqual(range.max);
    }
  });

  it("remembers per-preset overrides", () => {
    settings.setRunDefaults("cfg-1", {
      maxTasksToFind: 200,
      maxTasksToValidate: null,
    });
    expect(settings.getRunDefaults("cfg-1").maxTasksToFind).toBe(200);
    expect(settings.getRunDefaults("cfg-1").maxTasksToValidate).toBeNull();
    expect(settings.getRunDefaults("cfg-2")).toEqual(settings.DEFAULT_RUN_DEFAULTS);
  });
});

describe("quick-guide flag", () => {
  it("starts unseen and stays seen once marked", () => {
    const { result } = renderHook(() => settings.useGuide());
    expect(result.current).toEqual({ helpSeen: false });
    act(() => settings.markHelpSeen());
    expect(result.current).toEqual({ helpSeen: true });
  });
});

describe("clearLocalSettings", () => {
  it("clears saved tokens and preferences while preserving the device theme", () => {
    settings.setTokens({ litellmToken: "sk-lite" });
    settings.setPresetTags("cfg-1", ["nightly"]);
    settings.setRunDefaults("cfg-1", { maxTasksToFind: 2, maxTasksToValidate: 1 });
    settings.markHelpSeen();
    localStorage.setItem("benchroom.theme", "dark");

    settings.clearLocalSettings();

    expect(settings.getTokens()).toEqual(settings.EMPTY_TOKENS);
    expect(settings.getPresetTags("cfg-1")).toEqual([]);
    expect(settings.getRunDefaults("cfg-1")).toEqual(settings.DEFAULT_RUN_DEFAULTS);
    const { result } = renderHook(() => settings.useGuide());
    expect(result.current).toEqual({ helpSeen: false });
    expect(localStorage.getItem("benchroom.theme")).toBe("dark");
  });
});
