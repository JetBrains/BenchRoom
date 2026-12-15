import type { TaskInstance, TaskInstanceStats } from "../api/types";
import { pct } from "../util/format";

// The orchestrator reports a run's build status but not its progress. The one signal that
// actually moves is per-task TaskStatus, so everything is derived from a list of task
// instances. Callers choose the scope: a validation run's batches (per-run) or a
// whole collection (which can span several runs — the UI labels that case).
//
// Validation is one thing and its verdict is another: a task that has been through
// validation is *processed*, and it comes out either accepted (SUCCESS) or rejected
// (FAILED). Progress is how many are processed; the verdict is the split inside that.
export interface CollectionStats {
  total: number;
  pending: number;
  running: number;
  /** Processed, and validation kept it. */
  accepted: number;
  /** Processed, and validation threw it out. A rejected task is progress too. */
  rejected: number;
  processed: number;
  /** Share of tasks validation has finished with — what every bar fills to. */
  processedPct: number;
  /** The accepted part of that fill; the rest of it is rejected. */
  acceptedPct: number;
  projects: number;
  anyRunning: boolean;
  allDone: boolean;
}

export function computeStats(tasks: TaskInstance[]): CollectionStats {
  let pending = 0;
  let running = 0;
  let accepted = 0;
  let rejected = 0;
  const repos = new Set<string>();
  for (const t of tasks) {
    if (t.repo) repos.add(t.repo);
    switch (t.status) {
      case "PENDING":
        pending++;
        break;
      case "RUNNING":
        running++;
        break;
      case "SUCCESS":
        accepted++;
        break;
      case "FAILED":
        rejected++;
        break;
    }
  }
  const total = tasks.length;
  const processed = accepted + rejected;
  return {
    total,
    pending,
    running,
    accepted,
    rejected,
    processed,
    processedPct: pct(processed, total),
    acceptedPct: pct(accepted, total),
    projects: repos.size,
    anyRunning: running > 0,
    allDone: total > 0 && processed === total,
  };
}

/** Same shape as [computeStats], from the server's tallies instead of the rows. */
export function statsFromTallies(tallies: TaskInstanceStats): CollectionStats {
  const { total, pending, running, success: accepted, failed: rejected, projects } = tallies;
  const processed = accepted + rejected;
  return {
    total,
    pending,
    running,
    accepted,
    rejected,
    processed,
    processedPct: pct(processed, total),
    acceptedPct: pct(accepted, total),
    projects,
    anyRunning: running > 0,
    allDone: total > 0 && processed === total,
  };
}

// Full breakdown for a tooltip next to a bar or a count, so the number shown is
// never the only thing available.
export function describeStats(stats: CollectionStats): string {
  if (stats.total === 0) return "No tasks";
  return [
    `${stats.accepted} accepted`,
    `${stats.rejected} rejected`,
    `${stats.running} running`,
    `${stats.pending} pending`,
  ].join(" · ");
}
