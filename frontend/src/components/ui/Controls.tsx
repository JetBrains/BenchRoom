import type { ReactNode } from "react";
import type { RunKind, RunStatus, TaskStatus, ValidationJobStatus } from "../../api/types";
import { isRunActive } from "../../lib/buildControl";
import { describeStats, type CollectionStats } from "../../lib/stats";
import { Spinner } from "./Icons";

// ---- Task progress bar ----
/**
 * Fills to the processed share, split by verdict: green accepted, red rejected.
 * The rejected segment takes the remainder of the fill rather than its own
 * percentage, so the two always add up to exactly the number next to the bar.
 */
export function ProgressBar({ stats }: { stats: CollectionStats }) {
  return (
    <span className="progress" title={describeStats(stats)}>
      <span className="progress-accepted" style={{ width: `${stats.acceptedPct}%` }} />
      <span className="progress-rejected" style={{ width: `${Math.max(0, stats.processedPct - stats.acceptedPct)}%` }} />
    </span>
  );
}

// ---- Toggle switch ----
export function Toggle({ on, onChange }: { on: boolean; onChange: () => void }) {
  return (
    <button
      type="button"
      className={on ? "switch on" : "switch"}
      role="switch"
      aria-checked={on}
      onClick={(e) => {
        e.stopPropagation();
        onChange();
      }}
    >
      <span className="knob" />
    </button>
  );
}

// ---- Segmented control ----
export interface SegOption<T extends string> {
  value: T;
  label: string;
}
export function Segmented<T extends string>({
  options,
  value,
  onChange,
  size = "sm",
}: {
  options: SegOption<T>[];
  value: T;
  onChange: (v: T) => void;
  size?: "sm" | "lg";
}) {
  return (
    <div className={size === "lg" ? "segmented lg" : "segmented"}>
      {options.map((o) => (
        <button
          key={o.value}
          type="button"
          className={o.value === value ? "seg on" : "seg"}
          onClick={() => onChange(o.value)}
        >
          {o.label}
        </button>
      ))}
    </div>
  );
}

// ---- Run kind badge ----
export function KindBadge({ kind }: { kind: RunKind }) {
  const label = kind === "SEARCH" ? "SEARCH" : kind === "VALIDATION" ? "VALIDATION" : "RUN";
  const cls = kind === "SEARCH" ? "badge-search" : kind === "VALIDATION" ? "badge-validation" : "badge-unknown";
  return <span className={`badge ${cls}`}>{label}</span>;
}

// ---- Task status pill ----
const TASK_LABELS: Record<TaskStatus, string> = {
  PENDING: "Pending",
  RUNNING: "Running",
  SUCCESS: "Accepted",
  FAILED: "Rejected",
};
export function TaskStatusPill({ status }: { status: TaskStatus }) {
  const cls =
    status === "SUCCESS" ? "pill-success" : status === "FAILED" ? "pill-failed" : status === "RUNNING" ? "pill-running" : "pill-pending";
  return <span className={`pill ${cls}`}>{TASK_LABELS[status]}</span>;
}

// ---- Status badges (runs and their TeamCity builds) ----
// Icon + label, never colour alone. Blue for work in progress, green for done, red for failed, and
// neutral for states that need no attention (queued, stopped, unknown).
export type StatusTone = "running" | "queued" | "success" | "failed" | "stopped" | "unknown";

function StatusIcon({ tone, spinning }: { tone: StatusTone; spinning?: boolean }) {
  if (spinning) return <Spinner size={11} color="currentColor" />;
  switch (tone) {
    case "running":
      return <Spinner size={11} color="currentColor" />;
    case "success":
      return (
        <svg width="11" height="11" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round" aria-hidden>
          <path d="m3 8.5 3.2 3L13 4.5" />
        </svg>
      );
    case "failed":
      // Filled, so a failure still stands out in a long list.
      return (
        <svg width="12" height="12" viewBox="0 0 16 16" aria-hidden>
          <circle cx="8" cy="8" r="7.5" fill="currentColor" />
          <path d="m5.5 5.5 5 5m0-5-5 5" stroke="var(--panel)" strokeWidth="1.8" strokeLinecap="round" />
        </svg>
      );
    case "queued":
      return (
        <svg width="11" height="11" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" aria-hidden>
          <circle cx="8" cy="8" r="6.5" />
          <path d="M8 4.5V8l2.5 1.5" />
        </svg>
      );
    case "stopped":
      return (
        <svg width="10" height="10" viewBox="0 0 16 16" aria-hidden>
          <rect x="2.5" y="2.5" width="11" height="11" rx="2" fill="currentColor" />
        </svg>
      );
    case "unknown":
      return (
        <svg width="11" height="11" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" aria-hidden>
          <circle cx="8" cy="8" r="6.5" strokeDasharray="2.5 2" />
          <path d="M6.3 6.3a1.8 1.8 0 1 1 2.4 1.7c-.5.2-.7.6-.7 1.1M8 11.3v.1" />
        </svg>
      );
  }
}

export function StatusBadge({
  tone,
  label,
  title,
  spinning,
}: {
  tone: StatusTone;
  label: string;
  title?: string;
  spinning?: boolean;
}) {
  return (
    <span className={`status-badge status-${tone}`} title={title}>
      <StatusIcon tone={tone} spinning={spinning} />
      {label}
    </span>
  );
}

const BUILD_STATUS: Record<ValidationJobStatus, { label: string; tone: StatusTone }> = {
  PENDING: { label: "Pending", tone: "queued" },
  QUEUED: { label: "Queued", tone: "queued" },
  RUNNING: { label: "Running", tone: "running" },
  SUCCESS: { label: "Success", tone: "success" },
  FAILED: { label: "Failed", tone: "failed" },
  CANCELLED: { label: "Cancelled", tone: "stopped" },
  UNKNOWN: { label: "Unknown", tone: "unknown" },
};
export function BuildStatusBadge({ status }: { status: ValidationJobStatus }) {
  const s = BUILD_STATUS[status] ?? { label: status, tone: "unknown" };
  return <StatusBadge tone={s.tone} label={s.label} />;
}

const RUN_STATUS: Record<RunStatus, { label: string; tone: StatusTone; title: string }> = {
  NOT_STARTED: { label: "Not started", tone: "unknown", title: "No TeamCity build was launched for this run." },
  QUEUED: { label: "Queued", tone: "queued", title: "Waiting for a free TeamCity agent." },
  RUNNING: { label: "Running", tone: "running", title: "At least one TeamCity build is running." },
  FINISHED: { label: "Finished", tone: "success", title: "At least one TeamCity build finished. Open the run to see any that failed or were stopped." },
  FAILED: { label: "Failed", tone: "failed", title: "No TeamCity build finished, and at least one failed. Unfinished tasks went back to Pending." },
  STOPPED: { label: "Stopped", tone: "stopped", title: "Its builds were stopped before any finished. Unfinished tasks went back to Pending — resume to continue." },
  UNKNOWN: { label: "Unknown", tone: "unknown", title: "This run predates TeamCity status tracking. Open its builds in TeamCity to see how they ended." },
};
export function runStatusLabel(status: RunStatus): string {
  return RUN_STATUS[status].label;
}
export function RunStatusBadge({ status }: { status: RunStatus | undefined }) {
  if (!status) return null;
  const s = RUN_STATUS[status];
  return <StatusBadge tone={s.tone} label={s.label} title={s.title} spinning={isRunActive(status)} />;
}

// ---- Number field ----
/**
 * Whole-number input that cannot hold a value outside [min, max]: `max` on the
 * element only styles it invalid, so the value is clamped on the way in too, and
 * the ceiling is spelled out in the hint rather than silently swallowing digits.
 */
export function NumberField({
  label,
  value,
  onChange,
  min = 0,
  max,
  hint,
  width,
  action,
}: {
  label: string;
  value: number;
  onChange: (v: number) => void;
  min?: number;
  max?: number;
  hint?: string;
  width?: number;
  /** Control rendered beside the input, for a value worth offering in one click. */
  action?: ReactNode;
}) {
  const clamp = (v: number) => {
    if (!Number.isFinite(v)) return min;
    const floored = Math.max(min, Math.floor(v));
    return max === undefined ? floored : Math.min(max, floored);
  };
  const hints = [hint, max === undefined ? null : `max ${max.toLocaleString("en-US")}`].filter(Boolean);
  return (
    <Field label={label} hint={hints.join(" · ") || undefined} style={{ maxWidth: width ?? 160 }}>
      <div className="field-action-row">
        <input
          className="input"
          type="number"
          min={min}
          max={max}
          step={1}
          value={String(value)}
          onChange={(e) => onChange(e.target.value === "" ? min : clamp(Number(e.target.value)))}
        />
        {action}
      </div>
    </Field>
  );
}

// ---- Slider ----
/**
 * Whole-number range input. Used where the bounds are half the message: a track that
 * ends at `max` says "this is all you get" on its own, where a number field has to say
 * it in a hint and then refuse the digits you typed.
 *
 * `recommended` is drawn on the track and doubles as the way back to it, so a user
 * who dragged off it does not have to remember what it was.
 */
export function Slider({
  label,
  value,
  onChange,
  min,
  max,
  recommended,
  hint,
  minLabel,
  maxLabel,
}: {
  label: string;
  value: number;
  onChange: (v: number) => void;
  min: number;
  max: number;
  recommended?: number;
  hint?: ReactNode;
  minLabel?: string;
  maxLabel?: string;
}) {
  const span = max - min;
  // One legal value is not a choice: a track would render its thumb against the left
  // end while the readout said otherwise, which reads as a broken control.
  if (span <= 0) {
    return (
      <Field label={label}>
        <span className="slider-fixed">{value}</span>
        <span className="slider-hint">{hint}</span>
      </Field>
    );
  }
  // The thumb travels between its own half-widths, not the full track, so a mark
  // placed at a flat percentage drifts outwards towards the ends.
  const THUMB = 14;
  const offset = (v: number) => {
    const pct = ((v - min) / span) * 100;
    return `calc(${pct}% + ${((50 - pct) / 100) * THUMB}px)`;
  };
  return (
    <Field label={label}>
      <div className="slider-row">
        <div className="slider-track">
          <input
            className="slider"
            type="range"
            min={min}
            max={max}
            step={1}
            value={String(value)}
            onChange={(e) => onChange(Number(e.target.value))}
          />
          {recommended !== undefined && (
            <button
              type="button"
              className={value === recommended ? "slider-mark on" : "slider-mark"}
              style={{ left: offset(recommended) }}
              title={`Recommended: ${recommended}`}
              onClick={() => onChange(recommended)}
            />
          )}
        </div>
        <span className="slider-value">{value}</span>
      </div>
      <div className="slider-scale">
        <span>{minLabel ?? min}</span>
        <span>{maxLabel ?? max}</span>
      </div>
      <span className="slider-hint">{hint}</span>
    </Field>
  );
}

// ---- Labelled field wrapper ----
export function Field({
  label,
  hint,
  required,
  children,
  style,
}: {
  label: ReactNode;
  hint?: ReactNode;
  required?: boolean;
  children: ReactNode;
  style?: React.CSSProperties;
}) {
  return (
    <div className="field" style={style}>
      <label>
        {label} {required && <span className="req">*</span>}
      </label>
      {children}
      {hint && <span className="hint">{hint}</span>}
    </div>
  );
}
