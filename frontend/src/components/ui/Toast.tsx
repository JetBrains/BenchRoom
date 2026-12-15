import type { ToastKind, ToastMessage } from "../../app/context";
import { CheckIcon, ErrorIcon, WarnIcon } from "./Icons";

// Brighter than the page palette's amber/red: the toast sits on a near-black background.
function ToastIcon({ kind }: { kind: ToastKind }) {
  switch (kind) {
    case "warn":
      return <WarnIcon color="#F5B851" />;
    case "error":
      return <ErrorIcon color="#F4777F" />;
    case "success":
      return <CheckIcon color="#5FAD65" size={14} />;
  }
}

export function Toast({ toast, onDismiss }: { toast: ToastMessage | null; onDismiss: () => void }) {
  if (!toast) return null;
  return (
    <div className="toast">
      <ToastIcon kind={toast.kind} />
      <span>{toast.message}</span>
      {toast.action && (
        <button
          className="toast-action"
          onClick={() => {
            onDismiss();
            toast.action?.onClick();
          }}
        >
          {toast.action.label}
        </button>
      )}
    </div>
  );
}
