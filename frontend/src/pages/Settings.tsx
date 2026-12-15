import { useEffect, useState, type ReactNode } from "react";
import { api } from "../api/client";
import type { RunEnvParameters, MeResponse } from "../api/types";
import { useApp } from "../app/context";
import { InfoIcon, PlayIcon, WarnIcon } from "../components/ui/Icons";
import { blockingCredentials, listNames } from "../lib/credentials";
import { clearLocalSettings, setTokens, useTokens } from "../lib/settings";

interface TokenMeta {
  key: keyof RunEnvParameters;
  name: string;
  desc: ReactNode;
  /** Usernames and client ids are identities, not secrets, so they stay readable. */
  secret?: boolean;
  help?: ReactNode;
}


function ExternalLink({ href, children }: { href: string; children: ReactNode }) {
  return (
    <a href={href} target="_blank" rel="noreferrer">
      {children}
    </a>
  );
}

function TokenHelp({ children }: { children: ReactNode }) {
  return (
    <details className="muted" style={{ fontSize: 12, marginTop: 6, lineHeight: 1.6 }}>
      <summary style={{ cursor: "pointer" }}>How to create one</summary>
      {children}
    </details>
  );
}

const LITELLM_TOKEN_FIELD: TokenMeta = {
  key: "litellmToken",
  name: "Token",
  desc: "API key for your configured LiteLLM-compatible service",
  secret: true,
};
const YOUTRACK_TOKEN_FIELD: TokenMeta = {
  key: "youtrackToken",
  name: "YouTrack token",
  desc: "Required by search runs whose issue system is YouTrack",
  secret: true,
  help: (
    <>Create a permanent token in your configured YouTrack instance with read-only access to issues.</>
  ),
};

// Optional: a build environment can provide this when the caller leaves it blank.
const JIRA_TOKEN_FIELD: TokenMeta = {
  key: "jiraToken",
  name: "Jira token",
  desc: "Required by search runs whose issue system is Jira, unless the instance serves its issues publicly",
  secret: true,
  help: (
    <>
      Create one in your profile&apos;s <strong>Personal access tokens</strong> on that Jira instance. Jira Cloud API
      tokens don&apos;t work: the token is sent as a Bearer token.
    </>
  ),
};

const GITHUB_NEW_FINE_GRAINED_TOKEN_URL = "https://github.com/settings/personal-access-tokens/new";
const GITHUB_NEW_CLASSIC_TOKEN_URL = "https://github.com/settings/tokens/new";

function fieldId(key: keyof RunEnvParameters): string {
  return `token-${key}`;
}

function TokenRow({ field, value, optional }: { field: TokenMeta; value: string; optional?: boolean }) {
  return (
    <div className="token-row" style={field.help ? { alignItems: "flex-start" } : undefined}>
      <div className="grow">
        <div style={{ fontWeight: 500 }}>{field.name}</div>
        <div className="muted" style={{ fontSize: 12 }}>
          {field.desc}
        </div>
        {field.help && <TokenHelp>{field.help}</TokenHelp>}
      </div>
      {field.secret && value && <span className="pill pill-success">Set</span>}
      {field.secret && !value && !optional && <span className="pill pill-pending">Not set</span>}
      <input
        id={fieldId(field.key)}
        className="input"
        type={field.secret ? "password" : "text"}
        style={{ width: 220 }}
        placeholder={field.secret ? "Paste token…" : undefined}
        value={value}
        onChange={(e) => setTokens({ [field.key]: e.target.value } as Partial<RunEnvParameters>)}
      />
    </div>
  );
}

function GitHubTokenHelp() {
  return (
    <TokenHelp>
      A <ExternalLink href={GITHUB_NEW_FINE_GRAINED_TOKEN_URL}>fine-grained token</ExternalLink>:
      <ul style={{ margin: "2px 0 0", paddingLeft: 18 }}>
        <li>
          <strong>Resource owner:</strong> your account or organization
        </li>
        <li>
          <strong>Repository access:</strong> All repositories, or just the ones you plan to search
        </li>
        <li>
          <strong>Permissions:</strong> Contents, Pull requests and Issues set to Read-only
        </li>
      </ul>
      Or a <ExternalLink href={GITHUB_NEW_CLASSIC_TOKEN_URL}>classic token</ExternalLink> with the{" "}
      <span className="inline-code">repo</span> scope (<span className="inline-code">public_repo</span> is not enough),
      then authorize it according to your organization&apos;s SSO policy, if applicable.
    </TokenHelp>
  );
}

function TokenGroupHead({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <div className="token-group-head">
      <div className="token-group-title">{title}</div>
      {children}
    </div>
  );
}

function LiteLlmBaseUrlRow({ value }: { value: string }) {
  return (
    <div className="token-row">
      <div className="grow">
        <div style={{ fontWeight: 500 }}>Base URL</div>
        <div className="muted" style={{ fontSize: 12 }}>
          Required endpoint for your LiteLLM-compatible model service.
        </div>
      </div>
      <input
        id={fieldId("litellmBaseUrl")}
        className="input"
        style={{ width: 220 }}
        placeholder="https://your-service.example/v1"
        value={value}
        onChange={(e) => setTokens({ litellmBaseUrl: e.target.value })}
      />
    </div>
  );
}

export function Settings() {
  const tokens = useTokens();
  const { pendingLaunch, resumeLaunch } = useApp();
  const missing = pendingLaunch ? blockingCredentials(tokens, pendingLaunch.form.main, pendingLaunch.launch.type) : [];

  // The identity reported by the backend, when authentication is configured.
  const [me, setMe] = useState<MeResponse | null>(null);
  useEffect(() => {
    api.getMe().then(setMe).catch(() => setMe(null));
  }, []);

  // Arriving here from the New run button: put the caret in the first blank token
  // so it can be pasted straight away.
  useEffect(() => {
    const first = missing[0];
    if (first) document.getElementById(fieldId(first.key))?.focus();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [pendingLaunch]);

  return (
    <>
      <h1 className="h1" style={{ marginBottom: 4 }}>
        Settings
      </h1>
      <div className="muted" style={{ fontSize: 13, marginBottom: 20 }}>
        {me ? `${me.email} · owns the runs, presets and datasets you create` : ""}
      </div>

      <div className="col" style={{ maxWidth: 760, gap: 16 }}>
        {pendingLaunch && (
          <div className="banner banner-warn" style={{ margin: 0 }}>
            <WarnIcon />
            <div className="grow">
              <span style={{ fontWeight: 600 }}>Your run is waiting.</span>{" "}
              {missing.length > 0
                ? `Paste your ${listNames(missing)} below, then go back — tokens are saved in this browser and reused for every run.`
                : "Tokens saved. Go back and start it — nothing you filled in was lost."}
            </div>
            <button className="btn btn-primary btn-sm" style={{ flex: "none" }} onClick={resumeLaunch}>
              <PlayIcon />
              Back to your run
            </button>
          </div>
        )}

        <div className="card" style={{ overflow: "hidden" }}>
          <div className="card-head">
            <div>
              <h3 className="h3">Personal access tokens</h3>
              <div className="section-desc">Attached to your run requests automatically — you never paste tokens into run forms.</div>
            </div>
          </div>
          <div style={{ padding: "8px 20px 16px" }}>
            <div className="banner banner-info" style={{ marginTop: 12 }}>
              <InfoIcon />
              <span>
                Tokens are stored in this browser’s <span className="inline-code">localStorage</span> and sent with each
                run you start.
              </span>
            </div>
          </div>
          <div className="token-row" style={{ alignItems: "flex-start" }}>
            <div className="grow">
              <div style={{ fontWeight: 500 }}>GitHub token</div>
              <div className="muted" style={{ fontSize: 12 }}>
                Required by search runs whose VCS or issue system is GitHub · validation runs don&apos;t need it
              </div>
              <GitHubTokenHelp />
            </div>
            <span className={tokens.githubToken ? "pill pill-success" : "pill pill-pending"}>{tokens.githubToken ? "Set" : "Not set"}</span>
            <input
              id={fieldId("githubToken")}
              className="input"
              type="password"
              style={{ width: 220 }}
              placeholder="github_pat_…"
              value={tokens.githubToken}
              onChange={(e) => setTokens({ githubToken: e.target.value })}
            />
          </div>
          <TokenRow field={YOUTRACK_TOKEN_FIELD} value={tokens.youtrackToken} />
          <TokenRow field={JIRA_TOKEN_FIELD} value={tokens.jiraToken} optional />
          <TokenGroupHead title="LiteLLM" />
          <TokenRow field={LITELLM_TOKEN_FIELD} value={tokens.litellmToken} />
          <LiteLlmBaseUrlRow value={tokens.litellmBaseUrl} />
        </div>

        <div className="row">
          <button className="btn" onClick={clearLocalSettings}>
            Clear local settings
          </button>
        </div>
      </div>
    </>
  );
}
