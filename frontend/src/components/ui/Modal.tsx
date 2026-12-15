import { useEffect, useRef, type ReactNode } from "react";

interface ModalProps {
  title: ReactNode;
  onClose: () => void;
  children: ReactNode;
  footer?: ReactNode;
  /** Sits below the scrolling body, so a message about the action stays next to its button. */
  notice?: ReactNode;
  headerExtra?: ReactNode;
  size?: "sm" | "md" | "lg";
}

// Backdrop-click and Escape both close. The inner dialog stops propagation so
// clicks inside don't dismiss it. Mirrors the original Modal's behaviour.
export function Modal({ title, onClose, children, footer, notice, headerExtra, size = "lg" }: ModalProps) {
  const overlay = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      // A dialog opened from this one is rendered inside it, and the Escape is that dialog's.
      if (e.key === "Escape" && !overlay.current?.querySelector(".overlay")) onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [onClose]);

  const cls = size === "sm" ? "dialog sm" : size === "md" ? "dialog md" : "dialog";

  return (
    <div className="overlay" ref={overlay} onMouseDown={onClose}>
      <div className={cls} role="dialog" aria-modal="true" onMouseDown={(e) => e.stopPropagation()}>
        <div className="dialog-head">
          <div className="grow" style={{ minWidth: 0 }}>
            <h2 className="dialog-title">{title}</h2>
          </div>
          {headerExtra}
          <button className="dialog-x" aria-label="Close" onClick={onClose}>
            ✕
          </button>
        </div>
        <div className="dialog-body">{children}</div>
        {notice && <div className="dialog-notice">{notice}</div>}
        {footer && <div className="dialog-foot">{footer}</div>}
      </div>
    </div>
  );
}
