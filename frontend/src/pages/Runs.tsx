import { useEffect, useMemo, useState } from "react";
import { api } from "../api/client";
import type { MeResponse, PipelineRun, RunKind, RunStatus } from "../api/types";
import { runKind } from "../api/types";
import { EditableDatasetName } from "../components/EditableDatasetName";
import { FirstSteps } from "../components/FirstSteps";
import { KindBadge, ProgressBar, RunStatusBadge, Segmented } from "../components/ui/Controls";
import { Spinner } from "../components/ui/Icons";
import { useInView } from "../hooks/useInView";
import { RUNS_CACHE_KEY, refreshCached, useCached } from "../lib/cache";
import { fetchRunProgress, runProgressKey } from "../lib/runProgress";
import { describeStats } from "../lib/stats";
import { navigate } from "../lib/router";
import { formatNumber, formatRelative, shortId } from "../util/format";

// Runs and their progress refresh on the same beat, so a new run and its counts
// appear together rather than one after the other.
const RUNS_TTL_MS = 10_000;
const PROGRESS_TTL_MS = 10_000;

type TypeFilter = "all" | "search" | "validation";
// "all" (everyone's runs) is an admin view: the backend already limits what a USER
// can see to their own runs, so for them it adds nothing.
type Scope = "mine" | "shared" | "all";

function summarize(run: PipelineRun): string {
  const p = run.parameters;
  if (!p) return "—";
  if (p.searchParameters) {
    const bits = [`find ${formatNumber(p.searchParameters.maxTasksToFind)}`];
    if (p.specificRepoIdentifiers.length) bits.push(`${p.specificRepoIdentifiers.length} repos`);
    if (p.specificPrNumbers.length) bits.push(`${p.specificPrNumbers.length} PRs`);
    if (p.specificCommitHashes.length) bits.push(`${p.specificCommitHashes.length} commits`);
    return bits.join(" · ");
  }
  if (p.validationParameters) {
    const v = p.validationParameters;
    return `validate ${v.maxTasksToValidate == null ? "all" : formatNumber(v.maxTasksToValidate)} · ${v.maxParallelTeamCityBuilds ?? 1} TC builds`;
  }
  return "—";
}

interface Group {
  id: string;
  tag: string;
  ownerEmail: string;
  presetName: string;
  runs: PipelineRun[];
}

function groupByCollection(runs: PipelineRun[], typeFilter: TypeFilter): Group[] {
  const order: string[] = [];
  const map = new Map<string, Group>();
  for (const run of runs) {
    if (typeFilter !== "all" && runKind(run).toLowerCase() !== typeFilter) continue;
    const id = run.collection.id;
    if (!map.has(id)) {
      order.push(id);
      map.set(id, {
        id,
        tag: run.collection.tag,
        ownerEmail: run.collection.ownerEmail,
        presetName: run.parameters?.presetName ?? "—",
        runs: [],
      });
    }
    map.get(id)!.runs.push(run);
  }
  return order.map((id) => map.get(id)!).filter((g) => g.runs.length);
}

// Progress for one run, from the tasks of its own validation batches. Served from
// the cache so the list paints at once and the numbers move in place; only search
// runs, which own no batch, are skipped outright.
function RunProgressCell({ run, kind }: { run: PipelineRun; kind: RunKind }) {
  // A batch answers with whole task objects, so rows far down a long list wait
  // until they're scrolled to instead of competing with the visible ones.
  const [ref, inView] = useInView<HTMLSpanElement>();
  const enabled = kind === "VALIDATION" && inView;
  const { value: stats, loaded } = useCached(
    enabled ? runProgressKey(run.id) : null,
    () => fetchRunProgress(run.id),
    PROGRESS_TTL_MS,
  );

  const body = () => {
    if (kind !== "VALIDATION") {
      return (
        <span
          className="muted"
          title="A search run writes into the dataset, so it has no task counts of its own. Open the dataset to see them."
        >
          —
        </span>
      );
    }
    if (!loaded) return <span className="muted">{inView ? "…" : ""}</span>;
    if (!stats) {
      return (
        <span className="muted" title="This run launched no validation batch.">
          —
        </span>
      );
    }
    // The accepted/rejected split is in the bar's colours and the tooltip; spelled
    // out on every row it made the list noisy.
    return (
      <span className="row" style={{ gap: 8 }} title={`${describeStats(stats)} · ${formatNumber(stats.processed)} of ${formatNumber(stats.total)} processed`}>
        <ProgressBar stats={stats} />
        <span className="muted nowrap">
          {formatNumber(stats.processed)}/{formatNumber(stats.total)}
        </span>
      </span>
    );
  };

  return (
    <span ref={ref} style={{ fontSize: 12, minWidth: 0 }}>
      {body()}
    </span>
  );
}

// Only the states that may need a look; finished and stopped runs are the quiet majority.
const SUMMARIZED: { status: RunStatus; label: string; cls: string }[] = [
  { status: "RUNNING", label: "running", cls: "summary-running" },
  { status: "QUEUED", label: "queued", cls: "summary-queued" },
  { status: "FAILED", label: "failed", cls: "summary-failed" },
];

function GroupStatusSummary({ runs }: { runs: PipelineRun[] }) {
  const parts = SUMMARIZED.map((s) => ({ ...s, count: runs.filter((r) => r.status === s.status).length })).filter(
    (s) => s.count > 0,
  );
  if (parts.length === 0) return null;
  return (
    <span className="group-status nowrap">
      {parts.map((p) => (
        <span key={p.status} className={p.cls}>
          {p.count} {p.label}
        </span>
      ))}
    </span>
  );
}

function GroupCard({ group, me }: { group: Group; me: MeResponse | null }) {
  return (
    <div className="group">
      <div className="group-head">
        {/* Dataset tags and config names are user-supplied and can be very long;
            both shrink before the link on the right does. */}
        <EditableDatasetName
          collectionId={group.id}
          tag={group.tag}
          className="mono ellipsis"
          style={{ fontWeight: 600, maxWidth: "45%" }}
        />
        {!(me && group.ownerEmail === me.email) && (
          <span className="owner-label ellipsis" title={`Created by ${group.ownerEmail}`}>
            {group.ownerEmail}
          </span>
        )}
        <span className="muted ellipsis" style={{ fontSize: 12 }} title={group.presetName}>
          {group.presetName} · {group.runs.length} {group.runs.length === 1 ? "run" : "runs"}
        </span>
        <GroupStatusSummary runs={group.runs} />
        <div className="grow" />
        <a className="nowrap" onClick={() => navigate({ name: "dataset", id: group.id })}>
          Open dataset →
        </a>
      </div>
      {group.runs.map((run) => {
        const kind = runKind(run);
        return (
          <div
            key={run.id}
            className="list-row run-row clickable"
            role="button"
            tabIndex={0}
            onClick={() => navigate({ name: "run", id: run.id })}
            onKeyDown={(e) => {
              if (e.key === "Enter") navigate({ name: "run", id: run.id });
            }}
          >
            <KindBadge kind={kind} />
            <span className="mono" style={{ fontSize: 12, color: "var(--text-muted)" }}>
              {shortId(run.id, 12)}
            </span>
            <span className="ellipsis">{summarize(run)}</span>
            <span className="muted ellipsis" style={{ fontSize: 12 }} title={run.parameters?.presetName || "Custom config"}>
              {run.parameters?.presetName || "custom config"}
            </span>
            <span
              className={me && run.ownerEmail === me.email ? "owner-label owner-label-mine ellipsis" : "owner-label ellipsis"}
              title={me && run.ownerEmail === me.email ? "Started by you" : `Started by ${run.ownerEmail}`}
            >
              {run.ownerEmail}
            </span>
            <span>
              <RunStatusBadge status={run.status} />
            </span>
            <RunProgressCell run={run} kind={kind} />
            <span className="muted nowrap" style={{ fontSize: 12, textAlign: "right" }}>
              {formatRelative(run.createdAt)}
            </span>
          </div>
        );
      })}
    </div>
  );
}

export function Runs() {
  const { value: data, loaded, error, reload } = useCached(RUNS_CACHE_KEY, () => api.listRuns(50), RUNS_TTL_MS);
  // Loaded once per mount: identity changes only with a re-login, which reloads the page.
  const [me, setMe] = useState<MeResponse | null>(null);
  useEffect(() => {
    api.getMe().then(setMe).catch(() => setMe(null));
  }, []);
  const [pickedScope, setScope] = useState<Scope>("mine");
  const hasShared = !!me && (data ?? []).some((r) => r.ownerEmail !== me.email);
  // Once nothing is shared the switch is hidden, so a "shared" pick left from before must not keep the list empty.
  const scope: Scope = pickedScope === "shared" && !hasShared ? "mine" : pickedScope;
  const [typeFilter, setTypeFilter] = useState<TypeFilter>("all");

  const [refreshing, setRefreshing] = useState(false);

  // Until the identity arrives (or if /api/me fails) nothing is filtered out —
  // a wrongly empty list is worse than a briefly unscoped one.
  const scoped = useMemo(() => {
    const all = data ?? [];
    if (!me) return all;
    if (scope === "mine") return all.filter((r) => r.ownerEmail === me.email);
    if (scope === "shared") return all.filter((r) => r.ownerEmail !== me.email);
    return all;
  }, [data, me, scope]);

  const groups = useMemo(() => groupByCollection(scoped, typeFilter), [scoped, typeFilter]);
  const runCount = groups.reduce((a, g) => a + g.runs.length, 0);

  // The list and the per-row progress are separate cache entries, so refreshing
  // only the list would leave every bar on screen at its old numbers. Rows that
  // were never scrolled to have no loader registered and are skipped — they fetch
  // when they come into view anyway.
  async function refreshAll() {
    setRefreshing(true);
    try {
      await Promise.all([reload(), ...(data ?? []).map((r) => refreshCached(runProgressKey(r.id)))]);
    } finally {
      setRefreshing(false);
    }
  }

  return (
    <>
      <div className="page-head">
        <h1 className="h1">Runs</h1>
        <span className="muted">{runCount} runs</span>
        <div className="grow" />
        <button className="btn btn-sm" disabled={refreshing} onClick={refreshAll}>
          {refreshing && <Spinner size={11} color="currentColor" />}
          {refreshing ? "Refreshing…" : "Refresh"}
        </button>
      </div>

      <div className="row wrap" style={{ marginBottom: 16 }}>
        <select className="select" style={{ width: 140 }} value={typeFilter} onChange={(e) => setTypeFilter(e.target.value as TypeFilter)}>
          <option value="all">All types</option>
          <option value="search">Search</option>
          <option value="validation">Validation</option>
        </select>
        <div className="grow" />
        {hasShared && (
          <Segmented<Scope>
            options={[
              { value: "mine", label: "My runs" },
              { value: "shared", label: "Shared with me" }
            ]}
            value={scope}
            onChange={setScope}
          />
        )}
      </div>

      {!loaded && !error && <div className="placeholder">Loading runs…</div>}
      {error && <div className={data ? "muted" : "placeholder error"} style={{ fontSize: 12, marginBottom: 12 }}>
        {data ? `Showing cached runs — refresh failed: ${error}` : `Failed to load runs: ${error}`}
      </div>}
      {loaded && groups.length === 0 && (scope === "mine" && typeFilter === "all" ? (
        <FirstSteps />
      ) : (
        <div className="placeholder">
          {typeFilter === "all" ? "Nobody has shared a run with you yet." : `No ${typeFilter} runs to show.`}
        </div>
      ))}
      {groups.map((g) => (
        <GroupCard key={g.id} group={g} me={me} />
      ))}
    </>
  );
}
