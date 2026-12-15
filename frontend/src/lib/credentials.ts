import type { RunEnvParameters } from "../api/types";
import type { MainForm } from "./config";
import type { RunType } from "./launch";

// Every run needs a configured LiteLLM endpoint and key. Search runs additionally need tokens for
// the GitHub or YouTrack services selected by their preset.

export type CredentialContext = Pick<MainForm, "vcs" | "issue_system">;

export interface Credential {
  key: keyof RunEnvParameters;
  name: string;
}

export const GITHUB_TOKEN: Credential = { key: "githubToken", name: "GitHub token" };
export const LITELLM_TOKEN: Credential = { key: "litellmToken", name: "LiteLLM token" };
export const LITELLM_BASE_URL: Credential = { key: "litellmBaseUrl", name: "LiteLLM base URL" };
export const YOUTRACK_TOKEN: Credential = { key: "youtrackToken", name: "YouTrack token" };

export function needsGitHubToken(main: Pick<MainForm, "vcs" | "issue_system">): boolean {
  return main.vcs === "GITHUB" || main.issue_system === "GITHUB";
}

/** Validation only clones repositories; repositories, code changes and issues are fetched by the search. */
function requiredCredentials(main: CredentialContext, runType: RunType): Credential[] {
  const search: Credential[] = [];
  if (runType !== "validation") {
    if (needsGitHubToken(main)) search.push(GITHUB_TOKEN);
    if (main.issue_system === "YOUTRACK") search.push(YOUTRACK_TOKEN);
  }
  return [...search, LITELLM_TOKEN, LITELLM_BASE_URL];
}

/** What a start would be rejected for. Empty when the request can go out as is. */
export function blockingCredentials(tokens: RunEnvParameters, main: CredentialContext, runType: RunType): Credential[] {
  return requiredCredentials(main, runType).filter((c) => !String(tokens[c.key] ?? "").trim());
}

/** Human-readable names for missing settings. */
export function listNames(credentials: Credential[]): string {
  const names = credentials.map((c) => c.name);
  if (names.length <= 1) return names.join("");
  return `${names.slice(0, -1).join(", ")} and ${names[names.length - 1]}`;
}

/** Why the run cannot start, worded for the credentials that are missing. */
export function credentialBlockerMessage(missing: Credential[]): string | null {
  if (missing.length === 0) return null;
  const reasons = missing.map((c) => {
    if (c === GITHUB_TOKEN) return "the search reads GitHub";
    if (c === YOUTRACK_TOKEN) return "the search reads YouTrack issues";
    if (c === LITELLM_TOKEN) return "the run needs an LLM API key";
    return "the run needs a configured LiteLLM service endpoint";
  });
  return `No ${listNames(missing)}: ${reasons.join("; ")}.`;
}
