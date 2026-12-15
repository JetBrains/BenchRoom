import type { ReactNode } from "react";
import { useApp } from "../app/context";
import { navigate } from "../lib/router";
import { useTokens } from "../lib/settings";
import { CheckIcon, PlayIcon } from "./ui/Icons";

function Step({ n, done, title, children, action }: { n: number; done?: boolean; title: string; children: ReactNode; action?: ReactNode }) {
  return (
    <li className="first-step">
      <span className={done ? "help-num done" : "help-num"} aria-label={done ? `Step ${n}, done` : `Step ${n}`}>
        {done ? <CheckIcon color="var(--green-text)" size={12} /> : n}
      </span>
      <div className="grow" style={{ minWidth: 0 }}>
        <div className="first-step-title">{title}</div>
        <div className="muted first-step-desc">{children}</div>
      </div>
      {action}
    </li>
  );
}

// The Runs page's empty state for someone who has not started a run yet.
export function FirstSteps() {
  const { openLauncher, openHelp } = useApp();
  const tokens = useTokens();
  const tokensReady = Boolean(tokens.githubToken.trim() && tokens.litellmToken.trim() && tokens.litellmBaseUrl.trim());

  return (
    <div className="card first-steps">
      <h2 className="h3">Welcome to Benchroom</h2>
      <p className="muted first-steps-intro">Collect SWE-bench tasks from real repositories in three steps.</p>
      <ol className="first-steps-list">
        <Step
          n={1}
          done={tokensReady}
          title="Add your tokens"
          action={
            <button className={tokensReady ? "btn btn-sm" : "btn btn-primary btn-sm"} onClick={() => navigate({ name: "settings" })}>
              Open Settings
            </button>
          }
        >
          A GitHub token for searching and your LiteLLM-compatible API key and service URL. They are kept in this browser
          and attached to every run you start.
        </Step>
        <Step
          n={2}
          title="Run a search"
          action={
            <button className={tokensReady ? "btn btn-primary btn-sm" : "btn btn-sm"} onClick={() => openLauncher({ type: "search" })}>
              <PlayIcon color="currentColor" />
              Start a search
            </button>
          }
        >
          Find repositories and PRs or commits that match a preset's filters, and extract tasks from them into a dataset.
        </Step>
        <Step n={3} title="Validate the tasks">
          Build an execution environment for each task and keep the ones with fail-to-pass tests. Once a search has filled
          a dataset, choose <strong>Validation</strong> in <strong>New run</strong>.
        </Step>
      </ol>
      <div className="muted first-steps-foot">
        New here?{" "}
        <button className="link-btn" onClick={openHelp}>
          Open the quick guide
        </button>{" "}
        for a tour of every page.
      </div>
    </div>
  );
}
