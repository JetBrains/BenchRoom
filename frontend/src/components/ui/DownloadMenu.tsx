import { useCallback, useId, useRef, useState } from "react";
import { useDismiss } from "./useDismiss";
import { DownloadIcon } from "./Icons";

export interface DownloadOption {
  label: string;
  /** What the file holds, shown under the label so nobody has to download it to find out. */
  description: string;
  onSelect: () => void;
  disabled?: boolean;
}

/** A Download button that always opens its formats first: there is no default to fall back on. */
export function DownloadMenu({ options, preparing = false }: { options: DownloadOption[]; preparing?: boolean }) {
  const [open, setOpen] = useState(false);
  const wrap = useRef<HTMLDivElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const menuId = useId();
  const close = useCallback(() => setOpen(false), []);
  useDismiss(wrap, open, close);

  function closeOnEscape(e: React.KeyboardEvent) {
    if (e.key !== "Escape" || !open) return;
    close();
    trigger.current?.focus();
  }

  function choose(option: DownloadOption) {
    close();
    option.onSelect();
  }

  return (
    <div className="dropdown" ref={wrap} onKeyDown={closeOnEscape}>
      <button
        ref={trigger}
        type="button"
        className="btn btn-primary"
        aria-expanded={open}
        aria-controls={menuId}
        disabled={preparing}
        onClick={() => setOpen((o) => !o)}
      >
        <DownloadIcon />
        {preparing ? "Preparing…" : "Download"}
        <span aria-hidden>▾</span>
      </button>
      {open && (
        <div className="menu menu-narrow" id={menuId}>
          {options.map((o) => (
            <DownloadMenuItem key={o.label} option={o} onChoose={() => choose(o)} />
          ))}
        </div>
      )}
    </div>
  );
}

function DownloadMenuItem({ option, onChoose }: { option: DownloadOption; onChoose: () => void }) {
  const descriptionId = useId();
  return (
    <button
      type="button"
      className="menu-item stacked"
      aria-label={option.label}
      aria-describedby={descriptionId}
      disabled={option.disabled}
      onClick={onChoose}
    >
      <span className="menu-item-label">{option.label}</span>
      <span className="menu-item-desc" id={descriptionId}>
        {option.description}
      </span>
    </button>
  );
}
