import type { RunStatus, ValidationJob, ValidationJobStatus } from "../api/types";

const ACTIVE: ValidationJobStatus[] = ["PENDING", "QUEUED", "RUNNING"];
// Only a build that stopped or failed left work behind. A successful one has none (a search is
// repeated with a new run instead), and an UNKNOWN one may still be running for all BenchRoom knows.
const RESUMABLE: ValidationJobStatus[] = ["FAILED", "CANCELLED"];

export function isActive(job: ValidationJob): boolean {
  return ACTIVE.includes(job.status);
}

/**
 * The newest build of each batch (a search build is its own batch). Only these can be restarted:
 * an older one has already been superseded by its own restart.
 */
export function newestPerBatch(jobs: ValidationJob[]): Set<string> {
  const newest = new Map<string, ValidationJob>();
  for (const job of jobs) {
    const key = job.taskInstanceId ?? "";
    const current = newest.get(key);
    if (!current || job.createdAt > current.createdAt) newest.set(key, job);
  }
  return new Set([...newest.values()].map((j) => j.id));
}

export function canRestart(job: ValidationJob, newest: Set<string>): boolean {
  return newest.has(job.id) && RESUMABLE.includes(job.status);
}

/**
 * Whether "Resume" has something to pick up. The server still checks that the stopped batches
 * have Pending tasks left; this only decides whether to offer the button.
 */
export function hasResumableBuilds(jobs: ValidationJob[]): boolean {
  const newest = newestPerBatch(jobs);
  return jobs.some((j) => newest.has(j.id) && RESUMABLE.includes(j.status));
}

export function isRunActive(status: RunStatus | undefined): boolean {
  return status === "QUEUED" || status === "RUNNING";
}
