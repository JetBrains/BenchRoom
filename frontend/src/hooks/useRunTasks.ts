import { useMemo } from "react";
import { api } from "../api/client";
import type { TaskInstanceSummary, ValidationJob } from "../api/types";
import { fetchBatchProgress } from "../lib/runProgress";
import type { CollectionStats } from "../lib/stats";
import { useAsync } from "./useAsync";

export interface RunTasks {
  /** One per TeamCity build of the run; null until the first fetch resolves. */
  jobs: ValidationJob[] | null;
  batchIds: string[];
  /** Only the visible prefix across the run's batches; empty when it has none. */
  tasks: TaskInstanceSummary[] | null;
  stats: CollectionStats | null;
  loading: boolean;
  error: string | null;
  /** Refetch the job list now, e.g. right after stopping or restarting a build. */
  reloadJobs: () => void;
}

/**
 * The task instances a single run works on. The only link from a run to them is
 * its validation batches — one per build, carried on the job as `taskInstanceId`
 * — so a run without batches (every search run: it writes straight into the
 * collection) resolves to an empty list, and callers look its tasks up another way.
 *
 * `enabled: false` skips the requests entirely, for lists that already know a run
 * can't have batches.
 */
export function useRunTasks(runId: string, { enabled = true, pollMs = 8000, visible = 50 } = {}): RunTasks {
  const { data: jobResult, error: jobsError, reload: reloadJobs } = useAsync(
    async () => ({ runId, jobs: enabled ? await api.getValidationJobs(runId) : [] as ValidationJob[] }),
    [runId, enabled],
    pollMs,
  );

  const jobs = jobResult?.runId === runId ? jobResult.jobs : null;
  const batchIds = useMemo(
    () => [...new Set((enabled ? jobs ?? [] : []).map((j) => j.taskInstanceId).filter((b): b is string => !!b))].sort(),
    [jobs, enabled],
  );
  // Poll on the id list rather than the array identity, so a refreshed job list
  // naming the same batches doesn't restart the task fetch.
  const batchKey = batchIds.join(",");
  const { data: tasks, loading, error: taskError } = useAsync(
    async () => {
      const rows: TaskInstanceSummary[] = [];
      // A single budget across batches: 50 per batch would still fetch all 25 x 40 rows.
      for (const batchId of batchIds) {
        const remaining = visible - rows.length;
        if (remaining <= 0) break;
        rows.push(...await api.getBatchTaskPage(batchId, remaining));
      }
      return rows;
    },
    [runId, batchKey, visible],
    pollMs,
  );
  const { data: stats, error: statsError } = useAsync(
    () => fetchBatchProgress(batchIds),
    [runId, batchKey],
    pollMs,
  );

  return { jobs, batchIds, tasks, stats, loading, error: jobsError ?? taskError ?? statsError, reloadJobs };
}
