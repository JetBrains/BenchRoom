import { describe, expect, it } from "vitest";
import type { RunEnvParameters } from "../api/types";
import {
  blockingCredentials,
  credentialBlockerMessage,
  type CredentialContext,
  GITHUB_TOKEN,
  LITELLM_TOKEN,
  LITELLM_BASE_URL,
  listNames,
  YOUTRACK_TOKEN,
} from "./credentials";
import { EMPTY_TOKENS } from "./settings";

const NO_TOKENS: RunEnvParameters = { ...EMPTY_TOKENS, litellmBaseUrl: "" };

function on(
  vcs: CredentialContext["vcs"] = "GITHUB",
  issue_system: CredentialContext["issue_system"] = "GITHUB",
): CredentialContext {
  return { vcs, issue_system };
}

const JIRA_TOKEN = { key: "jiraToken", name: "Jira token" } as const;

describe("blockingCredentials", () => {
  it("requires a LiteLLM key and service endpoint for every run", () => {
    expect(blockingCredentials(NO_TOKENS, on(), "validation")).toEqual([LITELLM_TOKEN, LITELLM_BASE_URL]);
  });

  it("treats whitespace-only LiteLLM settings as missing", () => {
    expect(blockingCredentials({ ...EMPTY_TOKENS, litellmToken: "  ", litellmBaseUrl: "  " }, on(), "validation"))
      .toEqual([LITELLM_TOKEN, LITELLM_BASE_URL]);
  });

  it("passes once the LiteLLM key and endpoint are configured", () => {
    expect(blockingCredentials({ ...NO_TOKENS, litellmToken: "api-key", litellmBaseUrl: "https://llm.example.invalid" }, on(), "validation"))
      .toEqual([]);
  });

  it("does not require search-provider tokens for validation", () => {
    const tokens = { ...NO_TOKENS, litellmToken: "api-key", litellmBaseUrl: "https://llm.example.invalid" };
    expect(blockingCredentials(tokens, on("GITHUB", "YOUTRACK"), "validation")).toEqual([]);
  });

  it("survives a token field that is absent rather than empty", () => {
    const partial = { litellmBaseUrl: "" } as unknown as RunEnvParameters;
    expect(blockingCredentials(partial, on(), "validation")).toEqual([LITELLM_TOKEN, LITELLM_BASE_URL]);
  });
});

describe("blockingCredentials for a search", () => {
  it("needs the GitHub token on top of the LiteLLM key and endpoint", () => {
    expect(blockingCredentials(NO_TOKENS, on(), "search")).toEqual([GITHUB_TOKEN, LITELLM_TOKEN, LITELLM_BASE_URL]);
  });

  it("blocks on the GitHub token alone once LiteLLM is configured", () => {
    const tokens = { ...NO_TOKENS, litellmToken: "api-key", litellmBaseUrl: "https://llm.example.invalid" };
    expect(blockingCredentials(tokens, on(), "search")).toEqual([GITHUB_TOKEN]);
    expect(blockingCredentials({ ...tokens, githubToken: "  " }, on(), "search")).toEqual([GITHUB_TOKEN]);
  });

  it("passes with both", () => {
    expect(blockingCredentials({ ...EMPTY_TOKENS, litellmToken: "api-key", litellmBaseUrl: "https://llm.example.invalid", githubToken: "github_pat_x" }, on(), "search")).toEqual([]);
  });
});

describe("blockingCredentials for YouTrack issues", () => {
  it("needs the GitHub token for GitHub repositories with issues elsewhere", () => {
    const tokens = { ...NO_TOKENS, litellmToken: "api-key", litellmBaseUrl: "https://llm.example.invalid" };
    expect(blockingCredentials(tokens, on("GITHUB", "JIRA"), "search")).toEqual([GITHUB_TOKEN]);
  });

  it("needs the YouTrack token for a search", () => {
    const tokens = { ...NO_TOKENS, litellmToken: "api-key", litellmBaseUrl: "https://llm.example.invalid", githubToken: "github_pat_x" };
    expect(blockingCredentials(tokens, on("GITHUB", "YOUTRACK"), "search")).toEqual([YOUTRACK_TOKEN]);
  });

  it("treats a whitespace-only YouTrack token as missing", () => {
    const tokens = { ...EMPTY_TOKENS, litellmToken: "api-key", litellmBaseUrl: "https://llm.example.invalid", githubToken: "github_pat_x", youtrackToken: "  " };
    expect(blockingCredentials(tokens, on("GITHUB", "YOUTRACK"), "search")).toEqual([YOUTRACK_TOKEN]);
  });
});

describe("credentialBlockerMessage", () => {
  it("is null when nothing is missing", () => {
    expect(credentialBlockerMessage([])).toBeNull();
  });

  it("gives the reason of each missing setting", () => {
    expect(credentialBlockerMessage([LITELLM_TOKEN, LITELLM_BASE_URL])).toBe(
      "No LiteLLM token and LiteLLM base URL: the run needs an LLM API key; the run needs a configured LiteLLM service endpoint.",
    );
    expect(credentialBlockerMessage([GITHUB_TOKEN, LITELLM_TOKEN])).toBe(
      "No GitHub token and LiteLLM token: the search reads GitHub; the run needs an LLM API key.",
    );
  });

  it("names YouTrack as the reason for its token", () => {
    expect(credentialBlockerMessage([YOUTRACK_TOKEN])).toBe("No YouTrack token: the search reads YouTrack issues.");
  });
});

describe("listNames", () => {
  it("is empty for nothing to list", () => {
    expect(listNames([])).toBe("");
  });

  it("has no separator for a single name", () => {
    expect(listNames([LITELLM_TOKEN])).toBe("LiteLLM token");
  });

  it("joins two names with and", () => {
    expect(listNames([LITELLM_TOKEN, LITELLM_BASE_URL])).toBe("LiteLLM token and LiteLLM base URL");
  });

  it("commas all but the last name", () => {
    expect(listNames([LITELLM_TOKEN, LITELLM_BASE_URL, JIRA_TOKEN])).toBe(
      "LiteLLM token, LiteLLM base URL and Jira token",
    );
  });
});
