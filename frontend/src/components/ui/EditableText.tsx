import { useState, type CSSProperties, type KeyboardEvent } from "react";
import { useOptimisticValue } from "../../hooks/useOptimisticValue";
import { EditIcon, Spinner } from "./Icons";

export const BLANK_VALUE_MESSAGE = "Blank names are not allowed";

/**
 * A value with a pencil next to it that turns into a text field. Enter saves, Escape or leaving the
 * field cancels. The new value shows while it saves and reverts if [onSave] rejects. A blank value
 * is never saved; it goes to [onError] as [BLANK_VALUE_MESSAGE].
 */
export function EditableText({
  value,
  onSave,
  onError,
  label,
  as: Tag = "span",
  className,
  style,
}: {
  value: string;
  onSave: (next: string) => Promise<unknown>;
  onError?: (err: unknown) => void;
  /** What is being renamed, for the pencil's tooltip and the field's accessible name. */
  label: string;
  as?: "span" | "h1";
  className?: string;
  style?: CSSProperties;
}) {
  const optimistic = useOptimisticValue(value, onSave, onError);
  const [draft, setDraft] = useState<string | null>(null);

  function submit() {
    const next = draft;
    setDraft(null);
    if (next === null || next === optimistic.value) return;
    // The backend would reject it too; checking here spares the request.
    if (!next.trim()) {
      onError?.(new Error(BLANK_VALUE_MESSAGE));
      return;
    }
    void optimistic.save(next);
  }

  function onKeyDown(e: KeyboardEvent<HTMLInputElement>) {
    if (e.key === "Enter") submit();
    else if (e.key === "Escape") setDraft(null);
  }

  // Clicks and keys stop here so a row this sits in doesn't navigate when the name is edited.
  return (
    <span className="editable-text" style={style} onClick={(e) => e.stopPropagation()} onKeyDown={(e) => e.stopPropagation()}>
      {draft !== null ? (
        <input
          className="input mono"
          aria-label={label}
          autoFocus
          value={draft}
          onChange={(e) => setDraft(e.target.value)}
          onKeyDown={onKeyDown}
          onBlur={() => setDraft(null)}
        />
      ) : (
        <>
          <Tag className={className} title={optimistic.value}>
            {optimistic.value}
          </Tag>
          {optimistic.saving ? (
            <span className="icon-btn sm" aria-label="Saving">
              <Spinner size={11} color="currentColor" />
            </span>
          ) : (
            <button className="icon-btn sm" title={label} aria-label={label} onClick={() => setDraft(optimistic.value)}>
              <EditIcon />
            </button>
          )}
        </>
      )}
    </span>
  );
}
