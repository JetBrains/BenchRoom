import { api } from "../api/client";
import type { TaskInstanceStats } from "../api/types";
import { statsFromTallies, type CollectionStats } from "./stats";

/**
 * Task counts for one run, resolved through its validation batches (a job's
 * `taskInstanceId` is the batch id). Returns null for a run that owns no batch —
 * every search run, since those write straight into the collection.
 *
 * Batches are tallied server-side and summed here. `projects` is left at zero: a
 * repository can appear in several batches, so the sum would over-count, and no run
 * view shows it.
 */
export async function fetchRunProgress(runId: string): Promise<CollectionStats | null> {
  const jobs = await api.getValidationJobs(runId);
  const batchIds = [...new Set(jobs.map((j) => j.taskInstanceId).filter((b): b is string => !!b))];
  return fetchBatchProgress(batchIds);
}

/** Reuse the caller's batch IDs instead of fetching the job list again. */
export async function fetchBatchProgress(batchIds: string[]): Promise<CollectionStats | null> {
  if (batchIds.length === 0) return null;
  const perBatch = await Promise.all([...new Set(batchIds)].map((b) => api.getBatchTaskStats(b)));
  return statsFromTallies(perBatch.reduce(addTallies));
}

export function runProgressKey(runId: string): string {
  return `run-progress:${runId}`;
}

function addTallies(a: TaskInstanceStats, b: TaskInstanceStats): TaskInstanceStats {
  return {
    total: a.total + b.total,
    pending: a.pending + b.pending,
    running: a.running + b.running,
    success: a.success + b.success,
    failed: a.failed + b.failed,
    projects: 0,
  };
}
