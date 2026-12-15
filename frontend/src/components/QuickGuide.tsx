import { useApp } from "../app/context";
import { navigate, type Page } from "../lib/router";
import { markHelpSeen } from "../lib/settings";
import { Modal } from "./ui/Modal";

interface GuideRow {
  n: string;
  title: string;
  desc: string;
  go: () => void;
}

export function QuickGuide({ onClose }: { onClose: () => void }) {
  const { openLauncher } = useApp();

  const close = () => {
    markHelpSeen();
    onClose();
  };
  const goto = (page: Page) => {
    close();
    navigate(page);
  };

  const rows: GuideRow[] = [
    {
      n: "1",
      title: "Runs",
      desc: "The control center. Every search and validation run, grouped by dataset, with live-polling progress. Open a run to see its tasks, configuration and validation builds.",
      go: () => goto({ name: "runs" }),
    },
    {
      n: "2",
      title: "New run",
      desc: "Start a search or validation: pick a preset (or copy settings from a past run), tweak run-only options, launch. Your saved tokens are applied automatically.",
      go: () => {
        close();
        openLauncher();
      },
    },
    {
      n: "3",
      title: "Presets",
      desc: "Reusable run configurations — filters, LLM setup, docker — that fill the new-run dialog. Every value stays editable per run.",
      go: () => goto({ name: "presets" }),
    },
    {
      n: "4",
      title: "Datasets",
      desc: "SWE-bench-compatible datasets accumulated across runs: stats, task table and JSON or Harbor download.",
      go: () => goto({ name: "datasets" }),
    },
    {
      n: "5",
      title: "Settings",
      desc: "Service and provider tokens, stored locally and attached to runs — never pasted into run forms.",
      go: () => goto({ name: "settings" }),
    },
  ];

  return (
    <Modal
      title="Welcome to Benchroom"
      size="md"
      onClose={close}
      footer={
        <>
          <span className="grow muted" style={{ fontSize: 12 }}>
            Reopen this guide anytime with the ? in the header.
          </span>
          <button className="btn btn-primary" onClick={close}>
            Got it
          </button>
        </>
      }
    >
      {rows.map((r) => (
        <div key={r.n} className="help-row" onClick={r.go}>
          <span className="help-num">{r.n}</span>
          <div className="grow" style={{ minWidth: 0 }}>
            <div style={{ fontWeight: 600, fontSize: 14 }}>{r.title}</div>
            <div className="muted" style={{ fontSize: 13, lineHeight: "18px" }}>
              {r.desc}
            </div>
          </div>
          <span style={{ fontSize: 13, color: "var(--link)", flex: "none", marginTop: 2 }}>Open →</span>
        </div>
      ))}
    </Modal>
  );
}
