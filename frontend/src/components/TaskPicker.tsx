import { useMemo, useState } from "react";
import { api } from "../api/client";
import type { TaskInstanceSummary } from "../api/types";
import { useAsync } from "../hooks/useAsync";
import { formatNumber, shortId } from "../util/format";
import { SearchIcon } from "./ui/Icons";
import { Modal } from "./ui/Modal";

// The most tasks listed: a run takes at most MAX_TASKS_PER_RUN of them, and the filter narrows the rest down.
export const LISTED_TASKS = 5000;
// Ticking a row is the whole interaction, so only this many are drawn at once; the filter finds the others.
const DRAWN_ROWS = 300;

/**
 * Lists the dataset's pending tasks a new validation run may take, and lets the user tick the ones to validate.
 * [chosen] is the earlier choice; a task taken by another run since then is dropped from it. [maxTasks] is the most a
 * run with the dialog's settings validates, which depends on the preset's agent profile.
 */
export function TaskPicker({
  collectionId,
  datasetName,
  chosen,
  maxTasks,
  onCancel,
  onDone,
}: {
  collectionId: string;
  datasetName: string;
  chosen: string[];
  maxTasks: number;
  onCancel: () => void;
  onDone: (taskInstanceIds: string[]) => void;
}) {
  const { data: tasks, loading, error } = useAsync(() => api.getCollectionValidationCandidates(collectionId, LISTED_TASKS), [collectionId]);
  const [picked, setPicked] = useState(() => new Set(chosen));
  const [query, setQuery] = useState("");

  const listed = useMemo(() => tasks ?? [], [tasks]);
  const matching = useMemo(() => {
    const q = query.trim().toLowerCase();
    return q ? listed.filter((t) => t.instance_id.toLowerCase().includes(q) || t.repo.toLowerCase().includes(q)) : listed;
  }, [listed, query]);
  const pickedListed = useMemo(() => listed.filter((t) => picked.has(t.instance_id)).map((t) => t.instance_id), [listed, picked]);
  const tooMany = pickedListed.length > maxTasks;

  function toggle(id: string) {
    setPicked((p) => {
      const next = new Set(p);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  }

  function pickMatching(on: boolean) {
    setPicked((p) => {
      const next = new Set(p);
      for (const t of matching) {
        if (on) next.add(t.instance_id);
        else next.delete(t.instance_id);
      }
      return next;
    });
  }

  const footer = (
    <>
      <span className="grow muted" style={{ fontSize: 12 }}>
        {tooMany ? (
          <span className="form-error">A run with these settings validates at most {formatNumber(maxTasks)} tasks.</span>
        ) : (
          `${formatNumber(pickedListed.length)} chosen`
        )}
      </span>
      <button className="btn" onClick={onCancel}>
        Cancel
      </button>
      <button className="btn btn-primary" disabled={!tasks || tooMany} onClick={() => onDone(pickedListed)}>
        Done
      </button>
    </>
  );

  return (
    <Modal title={`Choose tasks to validate — ${datasetName}`} onClose={onCancel} footer={footer} size="md">
      {loading && !tasks && <div className="placeholder">Loading tasks…</div>}
      {error && <div className="placeholder error">Could not load the tasks: {error}</div>}
      {tasks && listed.length === 0 && (
        <div className="placeholder">No task of this dataset is waiting for validation: every pending one is in a run that is still going.</div>
      )}
      {listed.length > 0 && (
        <>
          <div className="row" style={{ gap: 8 }}>
            <div className="search-input grow">
              <SearchIcon />
              <input
                className="input"
                style={{ width: "100%" }}
                placeholder="Filter by task or repository"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
              />
            </div>
            <button className="btn btn-sm" disabled={matching.length === 0} onClick={() => pickMatching(true)}>
              Select {query.trim() ? "these" : "all"} {formatNumber(matching.length)}
            </button>
            <button className="btn btn-sm" disabled={!matching.some((t) => picked.has(t.instance_id))} onClick={() => pickMatching(false)}>
              Clear {query.trim() ? "these" : "all"}
            </button>
          </div>
          <div className="task-pick-list" role="list">
            {matching.slice(0, DRAWN_ROWS).map((t) => (
              <TaskRow key={t.instance_id} task={t} on={picked.has(t.instance_id)} onToggle={() => toggle(t.instance_id)} />
            ))}
            {matching.length === 0 && <div className="placeholder">No task matches.</div>}
          </div>
          <span className="muted" style={{ fontSize: 12 }}>
            {matching.length > DRAWN_ROWS && `Showing ${formatNumber(DRAWN_ROWS)} of ${formatNumber(matching.length)} matching tasks: filter to find the others. `}
            {listed.length >= LISTED_TASKS && `Only the first ${formatNumber(LISTED_TASKS)} tasks of the dataset are listed.`}
          </span>
        </>
      )}
    </Modal>
  );
}

function TaskRow({ task, on, onToggle }: { task: TaskInstanceSummary; on: boolean; onToggle: () => void }) {
  return (
    <label className="list-row clickable task-pick-row" role="listitem">
      <input type="checkbox" checked={on} onChange={onToggle} aria-label={task.instance_id} />
      <span className="mono ellipsis" style={{ fontSize: 12 }} title={task.instance_id}>
        {task.instance_id}
      </span>
      <span className="muted ellipsis" style={{ fontSize: 13 }} title={task.repo}>
        {task.repo}
      </span>
      <span className="mono" style={{ fontSize: 12 }}>
        {task.is_commit ? shortId(task.change_id, 8) : `#${task.change_id}`}
      </span>
    </label>
  );
}
