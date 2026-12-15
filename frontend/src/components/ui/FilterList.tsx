import type { ReactNode } from "react";
import type { FilterDef, FilterMap, FilterParamDef, FilterState, LanguageReview, Vcs } from "../../lib/config";
import {
  VCS_LABELS,
  enabledCount,
  filterNeedsAttention,
  isEmptyParam,
  isFilterInert,
  offeredSuggestion,
  paramProblem,
  supportsVcs,
} from "../../lib/config";
import type { Language } from "../../lib/languages";
import { Combobox, TokenInput } from "./Combobox";
import { Toggle } from "./Controls";

type Patch = Partial<FilterState>;

// Each group is an OR of patterns; the filter passes when every group matches.
function GroupsInput({
  groups,
  options,
  placeholder,
  onChange,
}: {
  groups: string[][];
  options: string[];
  placeholder?: string;
  onChange: (next: string[][]) => void;
}) {
  return (
    <div className="col" style={{ gap: 8 }}>
      {groups.map((g, gi) => (
        <div key={gi} className="group-editor">
          <span className="muted" style={{ fontSize: 12, flex: "none" }}>
            Group {gi + 1}
          </span>
          <TokenInput
            values={g}
            options={options}
            placeholder={placeholder}
            onChange={(next) => {
              const ng = groups.map((x) => x.slice());
              ng[gi] = next;
              onChange(ng);
            }}
          />
          {/* An empty group can never match, so it rejects every repository. */}
          {g.length === 0 && <span className="hint warn">Needs at least one pattern</span>}
          <button
            type="button"
            className="link-btn"
            style={{ color: "var(--text-muted)", fontSize: 12, marginLeft: "auto" }}
            onClick={() => onChange(groups.filter((_, k) => k !== gi))}
          >
            Remove
          </button>
        </div>
      ))}
      <button type="button" className="disclosure" onClick={() => onChange([...groups, []])}>
        + Add group
      </button>
    </div>
  );
}

function ParamInput({
  param,
  state,
  onChange,
  onCommit,
}: {
  param: FilterParamDef;
  state: FilterState;
  onChange: (patch: Patch) => void;
  onCommit: () => void;
}) {
  const raw = state[param.key];
  const set = (v: unknown) => onChange({ [param.key]: v });

  switch (param.kind) {
    case "tags":
      return (
        <TokenInput
          values={Array.isArray(raw) ? (raw as string[]) : []}
          options={param.options ?? []}
          placeholder={param.placeholder}
          onChange={set}
        />
      );
    case "groups":
      return (
        <GroupsInput
          groups={Array.isArray(raw) ? (raw as string[][]) : []}
          options={param.options ?? []}
          placeholder={param.placeholder}
          onChange={set}
        />
      );
    case "number": {
      // `min`/`max` on the element only mark it invalid, so clamp the value as well.
      const lo = param.min ?? 0;
      const clamp = (v: number) => {
        if (!Number.isFinite(v)) return lo;
        const floored = Math.max(lo, Math.floor(v));
        return param.max === undefined ? floored : Math.min(param.max, floored);
      };
      return (
        <input
          className="input"
          style={{ width: 120 }}
          type="number"
          min={lo}
          max={param.max}
          step={1}
          placeholder={param.placeholder}
          value={raw == null ? "" : String(raw)}
          onChange={(e) => set(e.target.value === "" ? (param.optional ? null : lo) : clamp(Number(e.target.value)))}
        />
      );
    }
    case "text":
      return (
        <Combobox
          value={String(raw ?? "")}
          options={param.options ?? []}
          placeholder={param.placeholder}
          onChange={set}
          onCommit={onCommit}
          width={param.width ?? 220}
        />
      );
    case "textarea":
      return (
        <textarea
          className="textarea"
          style={{ minHeight: 72, width: "100%" }}
          placeholder={param.placeholder}
          value={String(raw ?? "")}
          onChange={(e) => set(e.target.value)}
        />
      );
    case "select":
      return (
        <select className="select" value={String(raw ?? "")} onChange={(e) => set(e.target.value)}>
          {/* Without an option for "", the browser shows the first one, so a blank value looks chosen. */}
          {!raw && (
            <option value="" disabled>
              {param.placeholder ?? "Select…"}
            </option>
          )}
          {(param.options ?? []).map((o) => (
            <option key={o} value={o}>
              {param.optionLabel ? param.optionLabel(o) : o}
            </option>
          ))}
        </select>
      );
  }
}

// "All of package.json, tsconfig.json"; a filter with a single suggested list needs no label.
function describeSuggestion(def: FilterDef, suggestion: Record<string, string[]>): string {
  const lists = Object.entries(suggestion);
  if (lists.length === 1) return lists[0][1].join(", ");
  return lists
    .filter(([, values]) => values.length > 0)
    .map(([key, values]) => `${def.params?.find((p) => p.key === key)?.label ?? key} ${values.join(", ")}`)
    .join("; ");
}

// On a filter with several lists, an empty one beside a filled one is a requirement left out, not a gap.
function placeholderFor(def: FilterDef, param: FilterParamDef, state: FilterState): string | undefined {
  const leftOut = param.kind === "tags" && def.warnWhenAllEmpty && isEmptyParam(state[param.key]) && !isFilterInert(def, state);
  return leftOut ? "None required" : param.placeholder;
}

const joinLabels = (labels: string[]) =>
  labels.length > 1 ? `${labels.slice(0, -1).join(", ")} and ${labels[labels.length - 1]}` : labels[0];

/** Shown under the language field: where the language-dependent filters stand against the language. */
export function LanguageReviewNote({ review, onUseSuggestions }: { review: LanguageReview | null; onUseSuggestions: () => void }) {
  if (!review) return null;
  const { language, differing, unsuggested, patterns } = review;
  return (
    <>
      {differing.length > 0 && (
        <span className="hint" style={{ flexBasis: "100%" }}>
          {joinLabels(differing)} {differing.length === 1 ? "differs" : "differ"} from the {language} suggestions ·{" "}
          <button type="button" className="link-btn" onClick={onUseSuggestions}>
            Use the suggestions
          </button>
        </span>
      )}
      {unsuggested.map(({ from, filters }) => (
        <span key={from} className="hint warn" style={{ flexBasis: "100%" }}>
          No {language} suggestion for {joinLabels(filters)}: {filters.length === 1 ? "it still holds" : "they still hold"} {from}&apos;s
          values.
        </span>
      ))}
      {patterns && (
        <span className="hint warn" style={{ flexBasis: "100%" }}>
          The patterns in {joinLabels(patterns.filters)} were set for {patterns.from ?? "another language"} and don&apos;t change with
          the language — check they fit {language}.
        </span>
      )}
    </>
  );
}

function FilterRow({
  def,
  state,
  language,
  note,
  onChange,
  onCommit,
}: {
  def: FilterDef;
  state: FilterState;
  language?: Language;
  note?: ReactNode;
  onChange: (field: string, patch: Patch) => void;
  onCommit: (field: string) => void;
}) {
  const on = Boolean(state.enabled);
  const showParams = on && (def.params?.length ?? 0) > 0;
  const inert = showParams && isFilterInert(def, state);
  // Values the user edited are kept through a language change, so the language's own are offered instead.
  const offered = offeredSuggestion(def, state, language);
  return (
    <div className={on ? "filter-row on" : "filter-row"}>
      <label className="label" onClick={() => onChange(def.field, { enabled: !on })}>
        <Toggle on={on} onChange={() => onChange(def.field, { enabled: !on })} />
        <span className="col" style={{ gap: 1 }}>
          <span className="filter-name">{def.label}</span>
          <span className="muted" style={{ fontSize: 12, lineHeight: "16px" }}>
            {def.desc}
          </span>
        </span>
      </label>
      {showParams && (
        <div className="filter-params">
          {def.params!.map((p) => {
            const warn = paramProblem(p, state[p.key]);
            return (
              <div className="field" style={p.kind === "groups" || p.kind === "textarea" ? { flexBasis: "100%" } : undefined} key={p.key}>
                <label>{p.label}</label>
                <ParamInput
                  param={{ ...p, placeholder: placeholderFor(def, p, state) }}
                  state={state}
                  onChange={(patch) => onChange(def.field, patch)}
                  onCommit={() => onCommit(def.field)}
                />
                {warn ? <span className="hint warn">{warn}</span> : p.hint && <span className="hint">{p.hint}</span>}
              </div>
            );
          })}
          {def.warnWhenAllEmpty && inert && (
            <span className="hint warn" style={{ flexBasis: "100%" }}>
              {def.warnWhenAllEmpty}
            </span>
          )}
          {offered && language && (
            <span className="hint" style={{ flexBasis: "100%" }}>
              Suggested for {language.name}: {describeSuggestion(def, offered)} ·{" "}
              <button type="button" className="link-btn" onClick={() => onChange(def.field, offered)}>
                Use
              </button>
            </span>
          )}
          {note}
        </div>
      )}
    </div>
  );
}

// Advanced filters stay collapsed, so a problem or a suggestion among them has to be visible on the disclosure.
function moreFiltersLabel(advanced: FilterDef[], map: FilterMap, language: Language | undefined): string {
  const enabled = advanced.filter((d) => map[d.field]?.enabled);
  const bad = advanced.filter((d) => filterNeedsAttention(d, map[d.field])).length;
  const suggested = language ? enabled.filter((d) => offeredSuggestion(d, map[d.field], language)).length : 0;
  return (
    `Show ${advanced.length} more filters` +
    (enabled.length ? ` · ${enabled.length} enabled` : "") +
    (bad ? ` · ${bad} need${bad === 1 ? "s" : ""} attention` : "") +
    (suggested && language ? ` · ${suggested} ${suggested === 1 ? "has" : "have"} a ${language.name} suggestion` : "")
  );
}

export function FilterList({
  defs: allDefs,
  vcs,
  language,
  map,
  notes,
  onChange,
  onCommit = () => {},
  advancedOpen,
  onToggleAdvanced,
  note,
}: {
  defs: FilterDef[];
  /** Hides the filters this VCS can't evaluate and names them below the list. */
  vcs?: Vcs;
  /** The repository language, for the language-dependent filters' suggestions. */
  language?: Language;
  map: FilterMap;
  /** Shown under a filter's params, by field. */
  notes?: Partial<Record<string, ReactNode>>;
  onChange: (field: string, patch: Patch) => void;
  /** A filter's text field was committed: picked from its list, confirmed with Enter or left. */
  onCommit?: (field: string) => void;
  advancedOpen: boolean;
  onToggleAdvanced: () => void;
  note?: string;
}) {
  const defs = vcs ? allDefs.filter((d) => supportsVcs(d, vcs)) : allDefs;
  const unavailable = vcs ? allDefs.filter((d) => !supportsVcs(d, vcs)) : [];
  const primary = defs.filter((d) => !d.advanced);
  const advanced = defs.filter((d) => d.advanced);
  const moreLabel = advancedOpen ? "Hide advanced filters" : moreFiltersLabel(advanced, map, language);
  const row = (d: FilterDef) => (
    <FilterRow
      key={d.field}
      def={d}
      state={map[d.field] ?? { enabled: false }}
      language={language}
      note={notes?.[d.field]}
      onChange={onChange}
      onCommit={onCommit}
    />
  );

  return (
    <>
      {note !== undefined && (
        <div className="row baseline" style={{ gap: 8 }}>
          <span className="muted" style={{ fontSize: 12 }}>
            {note || `${enabledCount(defs, map)} of ${defs.length} enabled`}
          </span>
        </div>
      )}
      <div className="filter-list">
        {primary.map(row)}
        {advancedOpen && advanced.map(row)}
        {advanced.length > 0 && (
          <button type="button" className="filter-more" onClick={onToggleAdvanced}>
            <span className={advancedOpen ? "chev open" : "chev"}>▸</span>
            {moreLabel}
          </button>
        )}
      </div>
      {vcs && unavailable.length > 0 && (
        <span className="muted" style={{ fontSize: 12 }}>
          Not available on {VCS_LABELS[vcs]}: {unavailable.map((d) => d.label).join(", ")}.
        </span>
      )}
    </>
  );
}
