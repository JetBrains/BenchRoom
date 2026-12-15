import { useEffect, useId, useLayoutEffect, useMemo, useRef, useState } from "react";
import { useDismiss } from "./useDismiss";

// Free-form inputs with a suggestion list. The backend accepts arbitrary strings
// for languages, topics, file names, dependency coordinates and extensions, so the
// UI must never reduce those to a closed dropdown — the catalogs are only
// shortcuts. Anything typed is kept verbatim.

function matches(option: string, query: string): boolean {
  return option.toLowerCase().includes(query.trim().toLowerCase());
}

function isExact(option: string, query: string): boolean {
  return option.toLowerCase() === query.trim().toLowerCase();
}

// The menu is `position: fixed` and measured against the input: both the filter
// list and the run dialog's body clip their overflow, which would cut an
// absolutely positioned menu in half. Flips above the field when space below runs
// out, and re-measures while any ancestor scrolls so it stays glued.
function useMenuPosition(anchor: React.RefObject<HTMLElement>, open: boolean): React.CSSProperties {
  // Fixed from the very first render, before anything has been measured. The menu
  // is a child of the element it measures, so left in normal flow it would add its
  // own height to that element's box and place itself a menu's height too low.
  const [style, setStyle] = useState<React.CSSProperties>({ position: "fixed", visibility: "hidden" });
  useLayoutEffect(() => {
    if (!open) return;
    const place = () => {
      const el = anchor.current;
      if (!el) return;
      const r = el.getBoundingClientRect();
      const below = window.innerHeight - r.bottom - 8;
      const above = r.top - 8;
      const flip = below < 160 && above > below;
      setStyle({
        position: "fixed",
        left: r.left,
        minWidth: r.width,
        maxHeight: Math.max(80, Math.min(240, flip ? above : below)),
        ...(flip ? { bottom: window.innerHeight - r.top + 2 } : { top: r.bottom + 2 }),
      });
    };
    place();
    window.addEventListener("scroll", place, true);
    window.addEventListener("resize", place);
    return () => {
      window.removeEventListener("scroll", place, true);
      window.removeEventListener("resize", place);
    };
  }, [anchor, open]);
  return style;
}

const optionId = (listId: string, index: number) => `${listId}-opt-${index}`;

/** A menu row. Free-form inputs use the value as its own label; pickers don't. */
export interface Choice {
  id: string;
  label: string;
  /** Shown after the label, e.g. to tell apart two rows with the same label. */
  badge?: string;
}

const asChoices = (values: string[]): Choice[] => values.map((v) => ({ id: v, label: v }));

// Untouched field offers the whole catalog; once the user types we narrow it. Among plain options an
// exact match leads the list and is highlighted, so Enter takes it: with "Java" typed, "JavaScript"
// alone below the field would read as the only option. Not among `choices`: a row with the typed
// label may still be a different one, such as someone else's dataset of the same name, and Enter
// must keep meaning the typed name.
function narrowSuggestions(items: Choice[], query: string, plain: boolean): Choice[] {
  if (!query) return items;
  const hits = items.filter((o) => matches(o.label, query));
  if (!plain) return hits;
  return [...hits.filter((o) => isExact(o.label, query)), ...hits.filter((o) => !isExact(o.label, query))];
}

function exactMatchIndex(suggestions: Choice[], query: string, plain: boolean): number {
  return plain && suggestions[0] && isExact(suggestions[0].label, query) ? 0 : -1;
}

interface MenuProps {
  id: string;
  items: Choice[];
  active: number;
  style: React.CSSProperties;
  onPick: (value: string) => void;
  onHover: (index: number) => void;
  footer?: string;
}

function Menu({ id, items, active, style, onPick, onHover, footer }: MenuProps) {
  const activeItem = useRef<HTMLDivElement>(null);
  useEffect(() => {
    activeItem.current?.scrollIntoView({ block: "nearest" });
  }, [active]);
  return (
    <div className="combo-menu" id={id} role="listbox" style={style}>
      {items.map((o, i) => (
        <div
          key={o.id}
          id={optionId(id, i)}
          ref={i === active ? activeItem : undefined}
          role="option"
          aria-selected={i === active}
          className={i === active ? "combo-opt on" : "combo-opt"}
          onMouseEnter={() => onHover(i)}
          onMouseDown={(e) => {
            e.preventDefault();
            onPick(o.id);
          }}
        >
          {o.label}
          {o.badge && <span className="owner-label combo-opt-badge">{o.badge}</span>}
        </div>
      ))}
      {footer && <div className="combo-foot">{footer}</div>}
    </div>
  );
}

// preventDefault keeps the click from stealing focus (and from committing a draft
// on blur), so focus is moved explicitly.
function Arrow({ input, onToggle }: { input: React.RefObject<HTMLInputElement>; onToggle: () => void }) {
  return (
    <button
      type="button"
      className="combo-arrow"
      tabIndex={-1}
      aria-label="Show suggestions"
      onMouseDown={(e) => {
        e.preventDefault();
        input.current?.focus();
        onToggle();
      }}
    >
      ▾
    </button>
  );
}

// Shared arrow-key handling: returns true when the event was consumed.
function moveActive(
  e: React.KeyboardEvent,
  count: number,
  setOpen: (v: boolean) => void,
  setActive: (fn: (i: number) => number) => void,
): boolean {
  if (e.key !== "ArrowDown" && e.key !== "ArrowUp") return false;
  e.preventDefault();
  if (!count) return true;
  setOpen(true);
  const step = e.key === "ArrowDown" ? 1 : -1;
  setActive((i) => {
    const next = i + step;
    if (next < 0) return count - 1;
    if (next >= count) return 0;
    return next;
  });
  return true;
}

// ---- Single value ----
// `choices` replaces `options` when a picked row has to be told apart from the same text typed:
// picking one reports the row through `onPick` instead of its label through `onChange`.
// `onCommit` marks the value as final: an option picked, Enter pressed or the field left.
export function Combobox({
  value,
  options,
  choices,
  onChange,
  onPick,
  onCommit,
  placeholder,
  width = 220,
  mono = true,
}: {
  value: string;
  options?: string[];
  choices?: Choice[];
  onChange: (next: string) => void;
  onPick?: (choice: Choice) => void;
  onCommit?: () => void;
  placeholder?: string;
  width?: number;
  mono?: boolean;
}) {
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(-1);
  const wrap = useRef<HTMLDivElement>(null);
  const input = useRef<HTMLInputElement>(null);
  const listId = useId();
  const menuStyle = useMenuPosition(wrap, open);

  const close = () => {
    setOpen(false);
    setActive(-1);
  };
  useDismiss(wrap, open, close);

  const items = useMemo(() => choices ?? asChoices(options ?? []), [choices, options]);
  const plain = !choices;
  const suggestions = useMemo(() => narrowSuggestions(items, value, plain), [items, value, plain]);

  const pick = (choice: Choice) => {
    if (onPick) onPick(choice);
    else onChange(choice.label);
    close();
    onCommit?.();
  };

  function onKeyDown(e: React.KeyboardEvent<HTMLInputElement>) {
    if (moveActive(e, suggestions.length, setOpen, setActive)) return;
    if (e.key === "Enter") {
      if (open) e.preventDefault();
      // Nothing highlighted means the typed value stands as-is; just confirm it.
      if (open && active >= 0) pick(suggestions[active]);
      else {
        close();
        onCommit?.();
      }
    } else if (e.key === "Escape" && open) {
      e.preventDefault();
      close();
    }
  }

  return (
    <div className="combo" style={{ width }} ref={wrap}>
      <input
        ref={input}
        className={mono ? "input mono" : "input"}
        role="combobox"
        aria-expanded={open}
        aria-controls={listId}
        aria-autocomplete="list"
        aria-activedescendant={active >= 0 ? optionId(listId, active) : undefined}
        placeholder={placeholder}
        value={value}
        onChange={(e) => {
          onChange(e.target.value);
          setOpen(true);
          setActive(exactMatchIndex(narrowSuggestions(items, e.target.value, plain), e.target.value, plain));
        }}
        onFocus={() => setOpen(true)}
        onBlur={onCommit}
        onKeyDown={onKeyDown}
      />
      {items.length > 0 && <Arrow input={input} onToggle={() => (open ? close() : setOpen(true))} />}
      {open && suggestions.length > 0 && (
        <Menu
          id={listId}
          items={suggestions}
          active={active}
          style={menuStyle}
          onPick={(id) => {
            const choice = suggestions.find((c) => c.id === id);
            if (choice) pick(choice);
          }}
          onHover={setActive}
        />
      )}
    </div>
  );
}

// ---- Single value out of a closed list ----
// A <select> is the honest control for a closed list, but it can't be typed into,
// and one of these lists is dataset ids. So: filter as you type, but only ever
// commit an option — a query that matches nothing reverts on close.
export function SearchSelect({
  value,
  choices,
  onChange,
  placeholder,
  noMatch = "Nothing matches",
  width = 320,
  mono = true,
}: {
  value: string;
  choices: Choice[];
  onChange: (id: string) => void;
  placeholder?: string;
  noMatch?: string;
  width?: number;
  mono?: boolean;
}) {
  // Null means "not being edited": the input shows the chosen label instead of a query.
  const [query, setQuery] = useState<string | null>(null);
  const [active, setActive] = useState(-1);
  const wrap = useRef<HTMLDivElement>(null);
  const input = useRef<HTMLInputElement>(null);
  const listId = useId();
  const open = query !== null;
  const menuStyle = useMenuPosition(wrap, open);

  const close = () => {
    setQuery(null);
    setActive(-1);
  };
  useDismiss(wrap, open, close);

  const selected = choices.find((c) => c.id === value);
  const shown = useMemo(() => (query ? choices.filter((c) => matches(c.label, query)) : choices), [choices, query]);

  const pick = (id: string) => {
    onChange(id);
    close();
  };

  function onKeyDown(e: React.KeyboardEvent<HTMLInputElement>) {
    if (moveActive(e, shown.length, (v) => v && setQuery((q) => q ?? ""), setActive)) return;
    if (e.key === "Enter" && open) {
      e.preventDefault();
      // Narrowing to a single option and pressing Enter is the fast path; with the
      // list still ambiguous and nothing highlighted there is nothing to commit.
      if (active >= 0) pick(shown[active].id);
      else if (shown.length === 1) pick(shown[0].id);
      else close();
    } else if (e.key === "Escape" && open) {
      e.preventDefault();
      close();
    }
  }

  return (
    <div className="combo" style={{ width }} ref={wrap}>
      <input
        ref={input}
        className={mono ? "input mono" : "input"}
        role="combobox"
        aria-expanded={open}
        aria-controls={listId}
        aria-autocomplete="list"
        aria-activedescendant={active >= 0 ? optionId(listId, active) : undefined}
        placeholder={placeholder}
        value={open ? query : (selected?.label ?? "")}
        onChange={(e) => {
          setQuery(e.target.value);
          setActive(-1);
        }}
        // Typing over a chosen value should replace it, not append to it.
        onFocus={(e) => {
          setQuery("");
          e.target.select();
        }}
        // Picking an option closes the menu but keeps focus, so onFocus won't fire
        // again — without this, clicking the field afterwards would do nothing.
        onClick={() => setQuery((q) => q ?? "")}
        onKeyDown={onKeyDown}
      />
      {choices.length > 0 && <Arrow input={input} onToggle={() => (open ? close() : setQuery(""))} />}
      {open && (
        <Menu
          id={listId}
          items={shown}
          active={active}
          style={menuStyle}
          onPick={pick}
          onHover={setActive}
          footer={shown.length === 0 ? noMatch : undefined}
        />
      )}
    </div>
  );
}

// ---- List of values, rendered as removable chips ----
export function TokenInput({
  values,
  options,
  onChange,
  placeholder = "Type or pick…",
  width = 190,
}: {
  values: string[];
  options: string[];
  onChange: (next: string[]) => void;
  placeholder?: string;
  width?: number;
}) {
  const [draft, setDraft] = useState("");
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(-1);
  const wrap = useRef<HTMLDivElement>(null);
  const input = useRef<HTMLInputElement>(null);
  const listId = useId();
  const menuStyle = useMenuPosition(wrap, open);

  const close = () => {
    setOpen(false);
    setActive(-1);
  };
  useDismiss(wrap, open, close);

  const suggestions = useMemo(
    () => options.filter((o) => !values.includes(o) && (!draft || matches(o, draft))),
    [options, values, draft],
  );

  // Split on newlines only, so pasting a list yields chips. Commas are NOT
  // separators: several of these lists hold regexes, where `{1,3}` is legal.
  const add = (raw: string) => {
    const next = [...values];
    for (const part of raw.split("\n")) {
      const t = part.trim();
      if (t && !next.includes(t)) next.push(t);
    }
    onChange(next);
    setDraft("");
    setActive(-1);
  };

  function onKeyDown(e: React.KeyboardEvent<HTMLInputElement>) {
    if (moveActive(e, suggestions.length, setOpen, setActive)) return;
    if (e.key === "Enter") {
      const chosen = open && active >= 0 ? suggestions[active] : draft;
      if (!chosen.trim()) return;
      e.preventDefault();
      add(chosen);
    } else if (e.key === "Backspace" && !draft && values.length) {
      e.preventDefault();
      onChange(values.slice(0, -1));
    } else if (e.key === "Escape" && open) {
      e.preventDefault();
      close();
    }
  }

  return (
    <div className="token-input">
      {values.map((v, i) => (
        <span key={`${v}-${i}`} className="tag-input">
          {v}
          <button type="button" aria-label={`Remove ${v}`} onClick={() => onChange(values.filter((_, k) => k !== i))}>
            ✕
          </button>
        </span>
      ))}
      <div className="combo" style={{ width }} ref={wrap}>
        <input
          ref={input}
          className="input mono"
          role="combobox"
          aria-expanded={open}
          aria-controls={listId}
          aria-autocomplete="list"
          aria-activedescendant={active >= 0 ? optionId(listId, active) : undefined}
          placeholder={placeholder}
          value={draft}
          onChange={(e) => {
            setDraft(e.target.value);
            setOpen(true);
            setActive(-1);
          }}
          onFocus={() => setOpen(true)}
          onBlur={() => {
            // Commit on blur so a typed value is never silently lost.
            if (draft.trim()) add(draft);
          }}
          onKeyDown={onKeyDown}
        />
        {options.length > 0 && <Arrow input={input} onToggle={() => (open ? close() : setOpen(true))} />}
        {open && (suggestions.length > 0 || draft.trim().length > 0) && (
          <Menu
            id={listId}
            items={asChoices(suggestions)}
            active={active}
            style={menuStyle}
            onPick={add}
            onHover={setActive}
            footer={draft.trim() ? `Enter to add “${draft.trim()}”` : undefined}
          />
        )}
      </div>
    </div>
  );
}
