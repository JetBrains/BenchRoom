import { useEffect, useMemo, useState } from "react";
import { api } from "../api/client";
import { type MeResponse, type Preset } from "../api/types";
import { useApp } from "../app/context";
import { Dropdown } from "../components/ui/Dropdown";
import { SearchIcon } from "../components/ui/Icons";
import { useAsync } from "../hooks/useAsync";
import { presetSummary } from "../lib/config";
import { FEATURES } from "../lib/features";
import { navigate } from "../lib/router";
import { usePresetTags } from "../lib/settings";
import { formatRelative } from "../util/format";

export function Presets() {
  const { openShare } = useApp();
  const { data, loading, error } = useAsync(() => api.listPresets(), []);
  const { data: builtIns, error: builtInsError } = useAsync(() => api.listBuiltInPresets(), []);
  const [newMenuOpen, setNewMenuOpen] = useState(false);
  // Loaded once per mount: identity changes only with a re-login, which reloads the page.
  const [me, setMe] = useState<MeResponse | null>(null);
  useEffect(() => {
    api.getMe().then(setMe).catch(() => setMe(null));
  }, []);
  const tagsByPreset = usePresetTags();
  const [query, setQuery] = useState("");
  const [tagFilter, setTagFilter] = useState("");

  const allTags = useMemo(() => {
    const set = new Set<string>();
    Object.values(tagsByPreset).forEach((list) => list.forEach((t) => set.add(t)));
    return [...set].sort();
  }, [tagsByPreset]);

  const rows = useMemo(() => {
    const presets = data ?? [];
    const q = query.trim().toLowerCase();
    return presets.filter((p) => {
      const tags = tagsByPreset[p.id] ?? [];
      if (tagFilter && !tags.includes(tagFilter)) return false;
      if (!q) return true;
      return (
        p.name.toLowerCase().includes(q) || (p.description ?? "").toLowerCase().includes(q)
      );
    });
  }, [data, query, tagFilter, tagsByPreset]);

  return (
    <>
      <div className="page-head">
        <h1 className="h1">Presets</h1>
        <span className="muted">{(data ?? []).length} presets</span>
        <div className="grow" />
        <Dropdown label="+ New preset " className="btn btn-primary btn-sm" menuWidth={320} open={newMenuOpen} onOpenChange={setNewMenuOpen}>
          {!builtIns && (
            <div className="menu-label">{builtInsError ? `Failed to load the built-in presets: ${builtInsError}` : "Loading…"}</div>
          )}
          {(builtIns ?? []).map((s) => (
            <button key={s.name} className="menu-item" onClick={() => navigate({ name: "presetNew", builtIn: s.name })} title={s.description}>
              {s.name}
              <span className="note ellipsis trimmed">{s.description}</span>
            </button>
          ))}
        </Dropdown>
      </div>

      <div className="row wrap" style={{ marginBottom: 16 }}>
        <div className="search-input">
          <SearchIcon />
          <input className="input" placeholder="Search presets" value={query} onChange={(e) => setQuery(e.target.value)} />
        </div>
        {allTags.length > 0 && <span className="muted" style={{ fontSize: 12, marginLeft: 6 }}>Tags</span>}
        {allTags.map((t) => (
          <button
            key={t}
            className={t === tagFilter ? "filter-chip on" : "filter-chip"}
            onClick={() => setTagFilter((cur) => (cur === t ? "" : t))}
          >
            {t}
          </button>
        ))}
      </div>

      {loading && !data && <div className="placeholder">Loading presets…</div>}
      {error && <div className="placeholder error">Failed to load presets: {error}</div>}
      {data && rows.length === 0 && !error && (
        <div className="placeholder">No presets match. Create one with + New preset.</div>
      )}

      {rows.map((p) => (
        <PresetRow key={p.id} preset={p} tags={tagsByPreset[p.id] ?? []} me={me} onShare={() => openShare(p.name)} />
      ))}
    </>
  );
}

function PresetRow({ preset, tags, me, onShare }: { preset: Preset; tags: string[]; me: MeResponse | null; onShare: () => void }) {
  return (
    <div className="card hoverable" style={{ padding: "14px 16px", marginBottom: 8, display: "flex", alignItems: "center", gap: 16 }}>
      <div className="grow" style={{ minWidth: 0 }}>
        <div className="row" style={{ gap: 8, marginBottom: 2 }}>
          <a
            className="ellipsis"
            style={{ fontWeight: 600, color: "var(--text)" }}
            title={preset.name}
            onClick={() => navigate({ name: "presetEdit", id: preset.id })}
          >
            {preset.name}
          </a>
          {tags.map((t) => (
            <span key={t} className="chip">
              {t}
            </span>
          ))}
        </div>
        {preset.description && (
          <div className="muted ellipsis" style={{ fontSize: 13 }}>
            {preset.description}
          </div>
        )}
      </div>
      <span
        className={me && preset.ownerEmail === me.email ? "owner-label owner-label-mine" : "owner-label"}
        title={me && preset.ownerEmail === me.email ? "Created by you" : `Created by ${preset.ownerEmail}`}
      >
        {preset.ownerEmail}
      </span>
      <span className="muted nowrap" style={{ fontSize: 12 }}>
        {presetSummary(preset)}
      </span>
      <span className="muted nowrap" style={{ fontSize: 12 }}>
        {formatRelative(preset.updatedAt)}
      </span>
      <div className="row" style={{ gap: 6 }}>
        <button className="btn btn-sm" onClick={() => navigate({ name: "presetEdit", id: preset.id })}>
          Edit
        </button>
        {FEATURES.sharing && (
          <button className="btn btn-sm" onClick={onShare}>
            Share
          </button>
        )}
      </div>
    </div>
  );
}
