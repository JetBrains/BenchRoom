import { useEffect, useMemo, useState } from "react";
import { api } from "../api/client";
import type { MeResponse, TaskInstanceSummary, UnconvertibleTask } from "../api/types";
import { useApp } from "../app/context";
import { EditableDatasetName } from "../components/EditableDatasetName";
import { TaskStatusPill } from "../components/ui/Controls";
import { DownloadMenu, type DownloadOption } from "../components/ui/DownloadMenu";
import { BackIcon } from "../components/ui/Icons";
import { useAsync } from "../hooks/useAsync";
import { startDownload } from "../lib/download";
import { FEATURES } from "../lib/features";
import { navigate } from "../lib/router";
import { computeStats, statsFromTallies } from "../lib/stats";
import { formatNumber, pct, shortId } from "../util/format";

/** Task rows shown before "Load more". */
const TASK_PAGE = 50;

interface DatasetDownloads {
  accepted: number;
  total: number;
  acceptedJsonUrl: string;
  allJsonUrl: string;
  downloadHarbor: () => void;
}

function downloadOptions(d: DatasetDownloads): DownloadOption[] {
  return [
    {
      label: "Harbor",
      description:
        d.accepted > 0
          ? `The ${formatNumber(d.accepted)} accepted tasks as a zip of Harbor task directories.`
          : "No accepted tasks yet: a Harbor dataset holds only tasks that passed validation.",
      disabled: d.accepted === 0,
      onSelect: d.downloadHarbor,
    },
    {
      label: "JSON",
      description: `Only the ${formatNumber(d.accepted)} accepted tasks — the file to feed an agent harness.`,
      onSelect: () => startDownload(d.acceptedJsonUrl),
    },
    {
      label: "JSON raw data",
      description: `Every one of the ${formatNumber(d.total)} tasks, whatever state it reached.`,
      onSelect: () => startDownload(d.allJsonUrl),
    },
  ];
}

// Only the first task by name: a toast has no room for a list, and the reason is usually shared.
function describeUnconvertible(unconvertible: UnconvertibleTask[]): string {
  const [first, ...rest] = unconvertible;
  const more = rest.length > 0 ? ` (and ${rest.length} more)` : "";
  return `${first.instanceId} can't be converted — ${first.reason}${more}`;
}

function harborPartialMessage(unconvertible: UnconvertibleTask[], accepted: number): string {
  return (
    `The Harbor archive leaves out ${formatNumber(unconvertible.length)} of the ${formatNumber(accepted)} accepted tasks: ` +
    `${describeUnconvertible(unconvertible)}. They are still in the JSON download.`
  );
}

function harborUnavailableMessage(unconvertible: UnconvertibleTask[]): string {
  return `Harbor export failed: ${describeUnconvertible(unconvertible)}. Only JSON is available.`;
}

export function DatasetDetail({ id }: { id: string }) {
  const { openShare, toast } = useApp();
  const [visible, setVisible] = useState(TASK_PAGE);
  useEffect(() => setVisible(TASK_PAGE), [id]);
  const { data: tasks, loading, error, reload: reloadTasks } = useAsync(
    () => api.getCollectionTaskPage(id, visible),
    [id, visible],
    15000,
  );
  // The rows on screen are only the first page, so every total has to be counted server-side.
  const { data: tallies, error: statsError, reload: reloadTallies } = useAsync(() => api.getCollectionTaskStats(id), [id], 15000);
  const [removingId, setRemovingId] = useState<string | null>(null);
  const [checkingHarbor, setCheckingHarbor] = useState(false);
  const { data: collection, reload: reloadCollection } = useAsync(() => api.getCollection(id), [id]);
  // Loaded once per mount: identity changes only with a re-login, which reloads the page.
  const [me, setMe] = useState<MeResponse | null>(null);
  useEffect(() => {
    api.getMe().then(setMe).catch(() => setMe(null));
  }, []);
  const { data: runs } = useAsync(() => api.listRuns(200), [], 15000);

  // Until the name arrives there is nothing truthful to show but the id.
  const name = collection?.tag ?? shortId(id, 14);
  const datasetRuns = useMemo(() => (runs ?? []).filter((r) => r.collection.id === id), [runs, id]);
  const runCount = datasetRuns.length;
  const stats = tallies ? statsFromTallies(tallies) : computeStats([]);
  const shown = tasks ?? [];
  const accepted = stats.accepted;
  const isOwner = Boolean(me && collection && collection.ownerEmail === me.email);
  const columns = isOwner ? "1fr 200px 90px 110px 96px" : "1fr 200px 90px 110px";

  const acceptedJsonUrl = api.datasetDownloadUrl(id, "SUCCESS");

  async function downloadHarbor() {
    setCheckingHarbor(true);
    try {
      const { unconvertible } = await api.checkHarborExport(id);
      if (unconvertible.length === 0) {
        startDownload(api.harborDownloadUrl(id));
        return;
      }
      const offerJson = { label: "Download JSON", onClick: () => startDownload(acceptedJsonUrl) };
      // With nothing left to convert the archive would be empty, and an empty download only looks broken.
      if (unconvertible.length >= accepted) {
        toast(harborUnavailableMessage(unconvertible), "warn", offerJson);
        return;
      }
      toast(harborPartialMessage(unconvertible, accepted), "warn", offerJson);
      startDownload(api.harborDownloadUrl(id));
    } catch (e) {
      toast(e instanceof Error ? e.message : "Could not prepare the Harbor download", "warn");
    } finally {
      setCheckingHarbor(false);
    }
  }

  async function removeTask(task: TaskInstanceSummary) {
    const warning = task.status === "RUNNING" ? " A worker is validating it right now, and its result will be dropped." : "";
    if (!window.confirm(`Remove ${task.instance_id} from this dataset?${warning} The next search can collect it again.`)) return;
    setRemovingId(task.instance_id);
    try {
      await api.removeCollectionTask(id, task.instance_id);
      reloadTasks();
      reloadTallies();
    } catch (e) {
      toast(e instanceof Error ? e.message : "Could not remove the task", "warn");
    } finally {
      setRemovingId(null);
    }
  }

  return (
    <>
      <a className="back-link" onClick={() => navigate({ name: "datasets" })}>
        <BackIcon /> All datasets
      </a>

      <div className="row" style={{ gap: 12, marginBottom: 20 }}>
        {collection ? (
          <EditableDatasetName
            collectionId={id}
            tag={collection.tag}
            onRenamed={reloadCollection}
            as="h1"
            className="h1 mono ellipsis"
          />
        ) : (
          <h1 className="h1 mono ellipsis" title={name}>
            {name}
          </h1>
        )}
        {collection && (
          <span
            className={me && collection.ownerEmail === me.email ? "owner-label owner-label-mine" : "owner-label"}
            title={me && collection.ownerEmail === me.email ? "Created by you" : `Created by ${collection.ownerEmail}`}
          >
            {collection.ownerEmail}
          </span>
        )}
        <div className="grow" />
        {FEATURES.sharing && (
          <button className="btn" onClick={() => openShare(name)}>
            Share
          </button>
        )}
        <DownloadMenu
          preparing={checkingHarbor}
          options={downloadOptions({
            accepted,
            total: stats.total,
            acceptedJsonUrl,
            allJsonUrl: api.datasetDownloadUrl(id),
            downloadHarbor,
          })}
        />
      </div>

      {loading && !tasks && <div className="placeholder">Loading dataset…</div>}
      {(error || statsError) && <div className="placeholder error">Failed to load dataset: {error ?? statsError}</div>}

      {tasks && (
        <>
          {tallies ? <div className="stat-grid">
            <div className="stat">
              <div className="stat-k">Projects</div>
              <div className="stat-v">{formatNumber(stats.projects)}</div>
              <div className="stat-sub">distinct repositories</div>
            </div>
            <div className="stat">
              <div className="stat-k">Tasks</div>
              <div className="stat-v">{formatNumber(stats.total)}</div>
              <div className="stat-sub">SWE-bench compatible</div>
            </div>
            <div className="stat">
              <div className="stat-k">Accepted</div>
              <div className="stat-v">{formatNumber(stats.accepted)}</div>
              <div className="stat-sub">{pct(stats.accepted, stats.processed)}% of processed tasks</div>
            </div>
            <div className="stat">
              <div className="stat-k">Runs</div>
              <div className="stat-v">{formatNumber(runCount)}</div>
              <div className="stat-sub">wrote to this dataset</div>
            </div>
          </div> : <div className="placeholder">Loading statistics…</div>}

          <div className="card" style={{ overflow: "hidden" }}>
            <div className="card-head">
              <h3 className="h3">Tasks</h3>
              <span className="muted" style={{ fontSize: 13 }}>
                {tallies ? formatNumber(stats.total) : "…"} · SWE-bench compatible
              </span>
            </div>
            <div className="list-row table-head" style={{ gridTemplateColumns: columns }}>
              <span>Instance ID</span>
              <span>Repository</span>
              <span>Change</span>
              <span>Validation</span>
              {isOwner && <span />}
            </div>
            {shown.map((t) => (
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
                <TaskStatusPill status={t.status} />
                {isOwner && (
                  <button className="btn btn-sm" disabled={removingId === t.instance_id} onClick={() => removeTask(t)}>
                    Remove
                  </button>
                )}
              </div>
            ))}
            {tallies && stats.total === 0 && <div className="placeholder">No tasks in this dataset yet.</div>}
            {shown.length < stats.total && (
              <div className="row" style={{ gap: 12, padding: "10px 16px" }}>
                <span className="muted" style={{ fontSize: 12 }}>
                  Showing {formatNumber(shown.length)} of {formatNumber(stats.total)}.
                </span>
                <button className="btn" disabled={loading} onClick={() => setVisible((rows) => rows + TASK_PAGE)}>
                  Load more
                </button>
              </div>
            )}
          </div>
        </>
      )}
    </>
  );
}
