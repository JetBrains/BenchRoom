import { useEffect, useState, type ReactNode } from "react";
import { api } from "../api/client";
import {
  runKind,
  type Collection,
  type MeResponse,
  type PipelineRun,
  type PipelineRunParameters,
  type TaskInstanceSummary,
  type ValidationJob,
} from "../api/types";
import { useApp } from "../app/context";
import { BuildStatusBadge, KindBadge, ProgressBar, RunStatusBadge, TaskStatusPill } from "../components/ui/Controls";
import { BackIcon, PauseIcon, PlayIcon } from "../components/ui/Icons";
import { useAsync } from "../hooks/useAsync";
import { useRunTasks } from "../hooks/useRunTasks";
import { canRestart, hasResumableBuilds, isActive, isRunActive, newestPerBatch } from "../lib/buildControl";
import { buildForm, buildPayload, describeConfig, filterConfigError } from "../lib/config";
import { navigate } from "../lib/router";
import { fetchUnbatchedTaskPage, fetchUnbatchedTaskStats, unbatchedTaskScope } from "../lib/runTaskScope";
import { tokensForRequest } from "../lib/settings";
import { computeStats, statsFromTallies, type CollectionStats } from "../lib/stats";
import { formatNumber, formatRelative, formatTimestamp, shortId } from "../util/format";

/** Task rows shown before "Load more". */
const TASK_PAGE = 50;

function Stat({ k, v, sub, good }: { k: string; v: string; sub: string; good?: boolean }) {
  return (
    <div className="stat">
      <div className="stat-k">{k}</div>
      <div className="stat-v">{v}</div>
      <div className="stat-sub" style={good ? { color: "var(--green-text)" } : undefined}>
        {sub}
      </div>
    </div>
  );
}

interface StatusTile {
  label: string;
  count: (stats: CollectionStats) => number;
  sub: string;
  good?: boolean;
}

// One tile per task status, in lifecycle order. The four statuses partition the
// task list, so the tiles always add up to the total in the header. Percentages
// belong in that header and nowhere else: a "% of tasks" printed on a single tile
// reads as that tile's share of the run, which is not what it measured.
const STATUS_TILES: StatusTile[] = [
  { label: "Pending", count: (s) => s.pending, sub: "not started yet" },
  { label: "Running", count: (s) => s.running, sub: "in validation now" },
  { label: "Accepted", count: (s) => s.accepted, sub: "kept by validation", good: true },
  { label: "Rejected", count: (s) => s.rejected, sub: "thrown out by validation" },
];

function RunProgress({ stats, perRun }: { stats: CollectionStats; perRun: boolean }) {
  // Reads the same as the bar underneath it: both are the processed share. The
  // accepted/rejected split is the tiles' job, and the bar's colouring.
  const summary =
    stats.total === 0
      ? "no tasks yet"
      : `${formatNumber(stats.processed)} of ${formatNumber(stats.total)} tasks processed · ${stats.processedPct}%`;
  return (
    <>
      <div className="card pad" style={{ marginBottom: 16 }}>
        <div className="row" style={{ gap: 8, marginBottom: 10 }}>
          <span className="subsection-label">Progress</span>
          <span className="muted" style={{ fontSize: 12 }}>
            {perRun ? "the tasks this run validates" : "dataset-scoped — every run that wrote to this dataset"}
          </span>
          <div className="grow" />
          <span className="muted" style={{ fontSize: 12 }}>
            {summary}
          </span>
        </div>
        <ProgressBar stats={stats} />
      </div>

      <div className="stat-grid">
        {STATUS_TILES.map((t) => (
          <Stat key={t.label} k={t.label} v={formatNumber(t.count(stats))} sub={t.sub} good={t.good} />
        ))}
      </div>
    </>
  );
}

type TaskScope = "run" | "found" | "dataset";

const TASK_SCOPE_TEXT: Record<TaskScope, { title: string; tag: string; empty: string }> = {
  run: { title: "Tasks in this run", tag: "run-scoped", empty: "No tasks in this run yet." },
  found: { title: "Tasks found by this run", tag: "run-scoped", empty: "This run hasn't found any tasks yet." },
  dataset: { title: "Tasks in this dataset", tag: "dataset-scoped", empty: "No tasks in this dataset yet." },
};

// A search run's task status is whatever the validation runs over its dataset later did
// to them — not a result of this run. Only a validation run owns the status of the
// tasks it lists, so only it gets the column.
function TasksTable({
  tasks,
  total,
  scope,
  showStatus,
  onLoadMore,
  loading,
  empty,
}: {
  tasks: TaskInstanceSummary[];
  total: number | undefined;
  scope: TaskScope;
  showStatus: boolean;
  onLoadMore?: () => void;
  loading: boolean;
  empty?: ReactNode;
}) {
  const columns = showStatus ? "1fr 200px 90px 110px" : "1fr 200px 90px";
  const text = TASK_SCOPE_TEXT[scope];
  return (
    <div className="card" style={{ marginBottom: 16, overflow: "hidden" }}>
      <div className="card-head">
        <h3 className="h3">{text.title}</h3>
        <span className="muted" style={{ fontSize: 13 }}>
          {total === undefined ? "…" : formatNumber(total)}
        </span>
        <span className="muted" style={{ fontSize: 12, marginLeft: "auto" }}>
          {text.tag}
        </span>
      </div>
      <div className="list-row table-head" style={{ gridTemplateColumns: columns }}>
        <span>Instance ID</span>
        <span>Repository</span>
        <span>Change</span>
        {showStatus && <span>Status</span>}
      </div>
      {tasks.map((t) => (
        <div key={t.instance_id} className="list-row" style={{ gridTemplateColumns: columns }}>
          <span className="mono ellipsis" style={{ fontSize: 12 }} title={t.instance_id}>
            {t.instance_id}
          </span>
          <span className="muted ellipsis" style={{ fontSize: 13 }}>
            {t.repo}
          </span>
          <span className="mono" style={{ fontSize: 12 }}>
            {t.is_commit ? shortId(t.change_id, 8) : `#${t.change_id}`}
          </span>
          {showStatus && <TaskStatusPill status={t.status} />}
        </div>
      ))}
      {total === undefined && tasks.length === 0 && <div className="placeholder">Loading tasks…</div>}
      {total === 0 && <div className="placeholder">{empty ?? text.empty}</div>}
      {total !== undefined && tasks.length < total && (
        <div className="row" style={{ gap: 12, padding: "10px 16px" }}>
          <span className="muted" style={{ fontSize: 12 }}>
            Showing {formatNumber(tasks.length)} of {formatNumber(total)}.
          </span>
          {onLoadMore && (
            <button className="btn" disabled={loading} onClick={onLoadMore}>
              {loading ? "Loading…" : "Load more"}
            </button>
          )}
        </div>
      )}
    </div>
  );
}

/** Why a search run that ended can have found nothing, and where to look. Null while it can still find tasks. */
function noTasksFoundExplanation(run: PipelineRun, jobs: ValidationJob[]): ReactNode {
  if (run.status !== "FINISHED" && run.status !== "FAILED") return null;
  const logUrl = [...jobs].filter((j) => j.webUrl).sort((a, b) => b.createdAt.localeCompare(a.createdAt))[0]?.webUrl;
  return (
    <>
      This run {run.status === "FAILED" ? "failed" : "finished"} without finding any tasks. Check{" "}
      {logUrl ? (
        <a href={logUrl} target="_blank" rel="noreferrer">
          the TeamCity build log
        </a>
      ) : (
        "the log of its TeamCity build below"
      )}{" "}
      for the reason, then adjust the search: its filters may be too strict or not fit the repositories, or a token
      in <a onClick={() => navigate({ name: "settings" })}>Settings</a> may be outdated.
    </>
  );
}

function UntrackedSearchTasks({ collection }: { collection: Collection }) {
  return (
    <div className="card" style={{ marginBottom: 16, overflow: "hidden" }}>
      <div className="card-head">
        <h3 className="h3">{TASK_SCOPE_TEXT.found.title}</h3>
      </div>
      <div className="placeholder">
        This run was started before BenchRoom recorded which tasks a search run finds, so its own tasks can't be
        listed. <a onClick={() => navigate({ name: "dataset", id: collection.id })}>Open the dataset</a> to see
        every task found in it.
      </div>
    </div>
  );
}

function RunConfig({ runId, kind }: { runId: string; kind: ReturnType<typeof runKind> }) {
  const { toast } = useApp();
  const [open, setOpen] = useState(false);
  const [saving, setSaving] = useState(false);
  const { data: config, error } = useAsync(() => api.getRunConfig(runId), [runId]);

  async function saveAsPreset() {
    if (!config) return;
    setSaving(true);
    const form = buildForm(config);
    form.name = `run-${shortId(runId, 8).replace("…", "")}`;
    const emptyFilters = filterConfigError(form);
    if (emptyFilters) {
      toast(emptyFilters, "error");
      setSaving(false);
      return;
    }
    try {
      await api.createPreset(buildPayload(form));
      toast(`Preset "${form.name}" created from this run`);
    } catch (e) {
      toast(e instanceof Error ? e.message : "Could not save preset", "error");
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="card" style={{ marginBottom: 16, overflow: "hidden" }}>
      <div className="card-head">
        <h3 className="h3">Run configuration</h3>
        <span className="muted" style={{ fontSize: 13 }}>
          the settings this run was started with
        </span>
        <div className="grow" />
        <button className="btn btn-sm" disabled={!config || saving} onClick={saveAsPreset}>
          {saving ? "Saving…" : "Save as preset"}
        </button>
        <button className="disclosure" onClick={() => setOpen((o) => !o)}>
          <span className={open ? "chev open" : "chev"}>▸</span>
          {open ? "Hide details" : "Show details"}
        </button>
      </div>
      {error && <div className="placeholder">Run configuration isn't available for this run.</div>}
      {open &&
        config &&
        describeConfig(config, kind).map((g) => (
          <div className="cfg-group" key={g.title}>
            <div className="cfg-group-title">{g.title}</div>
            {g.rows.map((r) => (
              <div className="cfg-row" key={r.k}>
                <span className="muted">{r.k}</span>
                <span style={r.muted ? { color: "var(--text-muted)" } : undefined}>{r.v}</span>
              </div>
            ))}
          </div>
        ))}
    </div>
  );
}

/** Runs a build action, reports its outcome as a toast and refreshes what it changed. */
function useBuildAction(onDone: () => void) {
  const { toast } = useApp();
  const [busy, setBusy] = useState<string | null>(null);
  async function run(key: string, action: () => Promise<string>) {
    setBusy(key);
    try {
      toast(await action());
    } catch (e) {
      toast(e instanceof Error ? e.message : "TeamCity did not accept the request", "error");
    } finally {
      setBusy(null);
      onDone();
    }
  }
  return { busy, run };
}

function ValidationJobs({ jobs, onChanged }: { jobs: ValidationJob[]; onChanged: () => void }) {
  const { busy, run } = useBuildAction(onChanged);
  if (jobs.length === 0) return null;
  const newest = newestPerBatch(jobs);
  const columns = "116px 1fr 100px 120px 1.2fr 80px 90px";

  const stop = (j: ValidationJob) =>
    run(j.id, async () => {
      await api.stopBuild(j.id);
      return `Build ${shortId(j.id)} stopped — its running tasks are back to Pending`;
    });
  const restart = (j: ValidationJob) =>
    run(j.id, async () => {
      const { launchedBuildIds } = await api.restartBuild(j.id, { envParameters: tokensForRequest() });
      return `Restarted as build ${launchedBuildIds.map((b) => shortId(b)).join(", ")}`;
    });

  return (
    <div className="card" style={{ marginBottom: 16, overflow: "hidden" }}>
      <div className="card-head">
        <h3 className="h3">TeamCity builds</h3>
        <span className="muted" style={{ fontSize: 13 }}>
          {jobs.length}
        </span>
        <span className="muted" style={{ fontSize: 12, marginLeft: "auto" }}>
          live from TeamCity · a stopped or failed build returns its running tasks to Pending
        </span>
      </div>
      <div className="list-row table-head" style={{ gridTemplateColumns: columns }}>
        <span>Build</span>
        <span>Batch</span>
        <span>Status</span>
        <span>Updated</span>
        <span>Error</span>
        <span>TeamCity</span>
        <span />
      </div>
      {jobs.map((j) => (
        <div key={j.id} className="list-row" style={{ gridTemplateColumns: columns }}>
          <span className="mono" style={{ fontSize: 12 }}>
            {shortId(j.id, 10)}
          </span>
          <span className="mono ellipsis" style={{ fontSize: 12 }}>
            {j.taskInstanceId ?? "search"}
          </span>
          <BuildStatusBadge status={j.status} />
          <span className="muted" style={{ fontSize: 12 }}>
            {formatRelative(j.updatedAt)}
          </span>
          {/* A build that failed to launch never gets a webUrl, so this is the only place its reason shows. */}
          {j.errorMessage ? (
            <span className="ellipsis" style={{ fontSize: 12, color: j.status === "CANCELLED" ? "var(--text-muted)" : "var(--red)" }} title={j.errorMessage}>
              {j.errorMessage}
            </span>
          ) : (
            <span className="muted">—</span>
          )}
          {j.webUrl ? (
            <a href={j.webUrl} target="_blank" rel="noreferrer">
              Open ↗
            </a>
          ) : (
            <span className="muted">—</span>
          )}
          {isActive(j) ? (
            <button className="btn btn-sm" disabled={busy !== null} onClick={() => stop(j)}>
              {busy === j.id ? "Stopping…" : "Stop"}
            </button>
          ) : canRestart(j, newest) ? (
            <button
              className="btn btn-sm"
              disabled={busy !== null}
              title="Start a new TeamCity build for the tasks of this batch that are still Pending"
              onClick={() => restart(j)}
            >
              {busy === j.id ? "Starting…" : "Restart"}
            </button>
          ) : (
            <span />
          )}
        </div>
      ))}
    </div>
  );
}

/**
 * Stop and resume for the run as a whole. Resume restarts each stopped or failed batch that still
 * has Pending tasks, so the run continues where it was paused.
 */
function RunControls({ run, jobs, onChanged }: { run: PipelineRun; jobs: ValidationJob[]; onChanged: () => void }) {
  const { busy, run: act } = useBuildAction(onChanged);
  const active = isRunActive(run.status) || jobs.some(isActive);

  function stop() {
    if (!window.confirm("Stop every TeamCity build of this run? Tasks being validated go back to Pending.")) return;
    act("stop", async () => {
      const { stopped } = await api.stopRun(run.id);
      return `Stopped ${stopped} build${stopped === 1 ? "" : "s"} — resume any time to continue`;
    });
  }

  function resume() {
    act("resume", async () => {
      const { launchedBuildIds } = await api.resumeRun(run.id, { envParameters: tokensForRequest() });
      return `Resumed with ${launchedBuildIds.length} new build${launchedBuildIds.length === 1 ? "" : "s"}`;
    });
  }

  if (active) {
    return (
      <button className="btn" disabled={busy !== null} onClick={stop}>
        <PauseIcon />
        {busy === "stop" ? "Stopping…" : "Stop run"}
      </button>
    );
  }
  if (hasResumableBuilds(jobs)) {
    return (
      <button
        className="btn"
        disabled={busy !== null}
        title="Restart the stopped or failed builds for the tasks they did not finish"
        onClick={resume}
      >
        <PlayIcon color="currentColor" />
        {busy === "resume" ? "Resuming…" : "Resume"}
      </button>
    );
  }
  return null;
}

export function RunDetail({ id }: { id: string }) {
  const { data: run, loading, error, reload: reloadRun } = useAsync(() => api.getRun(id), [id], 8000);
  // Loaded once per mount: identity changes only with a re-login, which reloads the page.
  const [me, setMe] = useState<MeResponse | null>(null);
  useEffect(() => {
    api.getMe().then(setMe).catch(() => setMe(null));
  }, []);

  const [visible, setVisible] = useState(TASK_PAGE);
  useEffect(() => setVisible(TASK_PAGE), [id]);
  const { jobs, batchIds, tasks: batchTasks, stats: batchStats, loading: batchLoading, error: batchError, reloadJobs } =
    useRunTasks(id, { visible });
  const refreshBuilds = () => {
    reloadRun();
    reloadJobs();
  };

  // Search runs have no batch: their tasks are recorded as found by the run instead.
  // Wait for the job list before falling back, otherwise every validation run also
  // pulls its whole collection once.
  const perRun = batchIds.length > 0;
  const unbatchedScope = run && jobs !== null && !perRun ? unbatchedTaskScope(run) : null;
  const collectionId = run?.collection.id;
  const { data: unbatchedTasks, loading: unbatchedLoading, error: unbatchedError } = useAsync(
    () =>
      run && unbatchedScope
        ? fetchUnbatchedTaskPage(run, unbatchedScope, visible)
        : Promise.resolve<TaskInstanceSummary[]>([]),
    [unbatchedScope, id, collectionId, visible],
    8000,
  );
  // The rows on screen are only the first page, so the totals have to be counted server-side.
  const { data: unbatchedTallies, error: unbatchedStatsError } = useAsync(
    () => (run && unbatchedScope ? fetchUnbatchedTaskStats(run, unbatchedScope) : Promise.resolve(null)),
    [unbatchedScope, id, collectionId],
    8000,
  );

  if (loading && !run) return <div className="placeholder">Loading run…</div>;
  if (error && !run) return <div className="placeholder error">Failed to load run: {error}</div>;
  if (!run) return <div className="placeholder">Run not found.</div>;

  const kind = runKind(run);
  const tasks = (perRun ? batchTasks : unbatchedTasks) ?? [];
  const progress = perRun ? batchStats : unbatchedTallies ? statsFromTallies(unbatchedTallies) : null;
  // Never infer whole-run progress from a partial task page.
  const stats = progress ?? computeStats([]);
  const tasksLoading = perRun ? batchLoading : unbatchedLoading;
  const taskError = batchError ?? (perRun ? null : unbatchedError ?? unbatchedStatsError);
  const taskScope: TaskScope = perRun ? "run" : unbatchedScope === "found" ? "found" : "dataset";

  return (
    <>
      <a className="back-link" onClick={() => navigate({ name: "runs" })}>
        <BackIcon /> All runs
      </a>

      <div className="row" style={{ gap: 12, marginBottom: 4 }}>
        <KindBadge kind={kind} />
        <h1 className="h1 mono">{run.id}</h1>
        <span
          className={me && run.ownerEmail === me.email ? "owner-label owner-label-mine" : "owner-label"}
          title={me && run.ownerEmail === me.email ? "Started by you" : `Started by ${run.ownerEmail}`}
        >
          {run.ownerEmail}
        </span>
        {/* Derived from the run's TeamCity builds, which webhooks and a periodic TeamCity poll keep current. */}
        <RunStatusBadge status={run.status} />
        <div className="grow" />
        <RunControls run={run} jobs={jobs ?? []} onChanged={refreshBuilds} />
      </div>
      <RunPresentation run={run} />

      {/* A search run never validates anything, so its tasks are all pending by
          construction and the counts say nothing about the run. */}
      {kind !== "SEARCH" && (progress
        ? <RunProgress stats={stats} perRun={perRun} />
        : <div className="placeholder">Loading progress…</div>)}
      {taskError && <div className="placeholder error">Failed to refresh tasks or progress: {taskError}</div>}

      {unbatchedScope === "untracked" ? (
        <UntrackedSearchTasks collection={run.collection} />
      ) : (
        <TasksTable
          tasks={tasks}
          total={progress?.total}
          scope={taskScope}
          showStatus={kind === "VALIDATION"}
          loading={tasksLoading}
          onLoadMore={() => setVisible((shown) => shown + TASK_PAGE)}
          empty={taskScope === "found" ? noTasksFoundExplanation(run, jobs ?? []) : undefined}
        />
      )}
      <RunConfig runId={run.id} kind={kind} />
      <ValidationJobs jobs={jobs ?? []} onChanged={refreshBuilds} />
    </>
  );
}

// The ceiling the run was launched with. It's a launch parameter rather than
// progress, so it sits on the run's header line instead of among the counts.
function runTarget(p: PipelineRunParameters | null | undefined): string | null {
  if (p?.searchParameters) return `max ${formatNumber(p.searchParameters.maxTasksToFind)} tasks to find`;
  const v = p?.validationParameters;
  if (!v) return null;
  // Absent means a run predating the setting, which reused them like the default does.
  const fromScratch = p?.reuseExistingTasks === false ? " · validated from scratch" : "";
  return (
    (v.maxTasksToValidate == null
      ? "all pending tasks to validate"
      : `max ${formatNumber(v.maxTasksToValidate)} tasks to validate`) + fromScratch
  );
}

function RunPresentation({ run }: { run: PipelineRun }) {
  const p = run.parameters;
  const target = runTarget(p);
  // Naming repositories or changes makes the run skip the config's search filters entirely, so
  // these lists — not the filters shown further down — are what set its scope.
  const scope = [
    { label: "Repositories", values: p?.specificRepoIdentifiers ?? [] },
    { label: "Pull requests", values: (p?.specificPrNumbers ?? []).map(String) },
    { label: "Commits", values: p?.specificCommitHashes ?? [] },
  ].filter((s) => s.values.length > 0);

  return (
    <div className="muted" style={{ fontSize: 13, marginBottom: 20 }}>
      <div>
        Dataset{" "}
        <span className="mono ellipsis-inline" title={run.collection.tag}>
          {run.collection.tag}
        </span>{" "}
        · Started {formatTimestamp(run.createdAt)} · config{" "}
        <span className="ellipsis-inline" title={p?.presetName ?? undefined}>
          {p?.presetName ?? "—"}
        </span>
        {target && ` · ${target}`}
      </div>
      {scope.map((s) => (
        // A run can name dozens of repositories or changes; keep it to one line.
        <div key={s.label} className="ellipsis" style={{ marginTop: 4 }} title={s.values.join(", ")}>
          {s.label}: <span className="mono">{s.values.join(", ")}</span>
        </div>
      ))}
    </div>
  );
}
