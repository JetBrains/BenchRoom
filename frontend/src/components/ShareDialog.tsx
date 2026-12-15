import { useState } from "react";
import { useApp } from "../app/context";
import { Field, Segmented } from "./ui/Controls";
import { Modal } from "./ui/Modal";

function randomPassword(): string {
  // Not cryptographic — stands in until a real share API mints the credentials.
  const part = () => Math.random().toString(36).slice(2, 5);
  return `${part()}-${part()}-${part()}`;
}

// Hidden behind FEATURES.sharing: there is no share/tag/password endpoint, so
// "Share" publishes nothing. Kept as the design for the real flow.
export function ShareDialog({ name, onClose }: { name: string; onClose: () => void }) {
  const { toast } = useApp();
  const [access, setAccess] = useState<"view" | "edit">("view");
  const [tag, setTag] = useState(name);
  const [password, setPassword] = useState(randomPassword());
  const url = `${window.location.origin}/s/${tag || "…"}`;

  return (
    <Modal
      title={`Share ${name}`}
      size="sm"
      onClose={onClose}
      footer={
        <>
          <div className="grow" />
          <button className="btn" onClick={onClose}>
            Cancel
          </button>
          <button
            className="btn btn-primary"
            onClick={() => {
              toast("Sharing needs a backend — this is a placeholder and doesn’t publish anything.", "warn");
              onClose();
            }}
          >
            Share
          </button>
        </>
      }
    >
      <div className="banner banner-info" style={{ margin: 0 }}>
        <span>Sharing (tag + password) isn’t wired to a backend yet. This dialog previews the flow.</span>
      </div>
      <Field label="Access">
        <Segmented<"view" | "edit">
          size="lg"
          options={[
            { value: "view", label: "View only" },
            { value: "edit", label: "Can edit" },
          ]}
          value={access}
          onChange={setAccess}
        />
      </Field>
      <div className="row" style={{ gap: 16, alignItems: "flex-start" }}>
        <Field label="Share tag" required style={{ flex: 1 }}>
          <input className="input" value={tag} onChange={(e) => setTag(e.target.value)} />
        </Field>
        <Field label="Password" required style={{ flex: 1 }}>
          <div className="row" style={{ gap: 6 }}>
            <input className="input mono" value={password} onChange={(e) => setPassword(e.target.value)} />
            <button className="btn btn-sm" title="Regenerate" onClick={() => setPassword(randomPassword())}>
              ↻
            </button>
          </div>
        </Field>
      </div>
      <div className="row" style={{ gap: 8, background: "var(--bg)", border: "1px solid var(--border)", borderRadius: 4, padding: "8px 12px" }}>
        <span className="mono muted ellipsis grow" style={{ fontSize: 12 }}>
          {url}
        </span>
        <button
          className="btn btn-sm"
          onClick={() => {
            void navigator.clipboard?.writeText(url);
            toast("Link copied");
          }}
        >
          Copy link
        </button>
      </div>
    </Modal>
  );
}
