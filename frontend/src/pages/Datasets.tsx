import { useEffect, useMemo, useState } from "react";
import { api } from "../api/client";
import type { MeResponse } from "../api/types";
import { useAsync } from "../hooks/useAsync";
import { summarizeDatasets, type DatasetSummary } from "../lib/datasets";
import { navigate } from "../lib/router";
import { statsFromTallies } from "../lib/stats";
import { formatNumber, formatRelative } from "../util/format";

function Row({ row, me }: { row: DatasetSummary; me: MeResponse | null }) {
  const { data: tallies } = useAsync(() => api.getCollectionTaskStats(row.collection.id), [row.collection.id], 30000);
  const stats = tallies ? statsFromTallies(tallies) : null;
  return (
    <div
      className="list-row clickable"
      style={{ gridTemplateColumns: "1.4fr minmax(140px, 0.9fr) 90px 140px 90px 130px 70px" }}
      role="button"
      tabIndex={0}
      onClick={() => navigate({ name: "dataset", id: row.collection.id })}
      onKeyDown={(e) => {
        if (e.key === "Enter") navigate({ name: "dataset", id: row.collection.id });
      }}
    >
      <span className="mono ellipsis" style={{ fontWeight: 600, fontSize: 13 }} title={row.collection.tag}>
        {row.collection.tag}
      </span>
      <span
        className={me && row.collection.ownerEmail === me.email ? "owner-label owner-label-mine ellipsis" : "owner-label ellipsis"}
        title={me && row.collection.ownerEmail === me.email ? "Created by you" : `Created by ${row.collection.ownerEmail}`}
      >
        {row.collection.ownerEmail}
      </span>
      <span>{row.runs}</span>
      <span>{stats ? formatNumber(stats.total) : "…"}</span>
      <span>{stats ? formatNumber(stats.projects) : "…"}</span>
      <span className="muted" style={{ fontSize: 12 }}>
        {formatRelative(row.latest)}
      </span>
      <span style={{ color: "var(--link)", fontSize: 13 }}>Open →</span>
    </div>
  );
}

export function Datasets() {
  const { data, loading, error } = useAsync(() => api.listCollections(), [], 15000);
  // Loaded once per mount: identity changes only with a re-login, which reloads the page.
  const [me, setMe] = useState<MeResponse | null>(null);
  useEffect(() => {
    api.getMe().then(setMe).catch(() => setMe(null));
  }, []);
  // Only for the per-dataset run count; the dataset list itself no longer depends
  // on a dataset having been touched by one of the runs that come back here.
  const { data: runs } = useAsync(() => api.listRuns(200), [], 15000);
  const rows = useMemo(() => summarizeDatasets(data ?? [], runs ?? []), [data, runs]);

  return (
    <>
      <div className="page-head">
        <h1 className="h1">Datasets</h1>
        <span className="muted">{rows.length} datasets</span>
      </div>
      <div className="muted" style={{ fontSize: 13, marginBottom: 16 }}>
        A dataset accumulates tasks across every run that writes to the same dataset name. Datasets are SWE-bench
        compatible.
      </div>

      {loading && !data && <div className="placeholder">Loading datasets…</div>}
      {error && <div className="placeholder error">Failed to load datasets: {error}</div>}
      {data && rows.length === 0 && !error && <div className="placeholder">No datasets yet.</div>}

      {rows.length > 0 && (
        <div className="card" style={{ overflow: "hidden" }}>
          <div className="list-row table-head" style={{ gridTemplateColumns: "1.4fr minmax(140px, 0.9fr) 90px 140px 90px 130px 70px" }}>
            <span>Dataset</span>
            <span>Owner</span>
            <span>Runs</span>
            <span>Tasks</span>
            <span>Projects</span>
            <span>Updated</span>
            <span />
          </div>
          {rows.map((r) => (
            <Row key={r.collection.id} row={r} me={me} />
          ))}
        </div>
      )}
    </>
  );
}
