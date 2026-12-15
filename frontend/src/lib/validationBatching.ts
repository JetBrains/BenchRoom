// How a validation run is split across worker builds.
//
// A build runs its batch one task at a time, so a batch's wall clock is its size times
// the per-task time, and TeamCity kills a build at TC_BUILD_LIMIT_MINUTES. Everything
// below follows from that one wall: the batch ceiling is what keeps a build under it
// with room for tasks slower than the estimate, and the run ceiling is just that batch
// ceiling times the builds we will queue.

/** Maximum supported build duration. */
export const TC_BUILD_LIMIT_MINUTES = 8 * 60;

/** Rough per-task validation time. Tasks vary wildly, hence the margin below. */
export const MINUTES_PER_TASK = 10;

/**
 * At MINUTES_PER_TASK each, a batch this size uses most of TC_BUILD_LIMIT_MINUTES and
 * leaves the rest as margin for tasks that run long. Above it the batch is a coin flip
 * against the kill.
 */
export const MAX_TASKS_PER_BATCH = 40;

/**
 * Every non-empty build needs at least one task.
 */
export const MIN_TASKS_PER_BATCH = 1;

/**
 * The build queue itself copes with far more, but it is shared with every other team,
 * so this is what one orchestrator run may take of it.
 */
export const MAX_PARALLEL_TC_BUILDS = 25;

/** Both ceilings at once: MAX_PARALLEL_TC_BUILDS batches of MAX_TASKS_PER_BATCH. */
export const MAX_TASKS_PER_RUN = MAX_TASKS_PER_BATCH * MAX_PARALLEL_TC_BUILDS;

/**
 * What the recommendation aims a build at. `MAX_TASKS_PER_BATCH` is a safety ceiling
 * rather than a good batch size — filling it makes every run a wait of nearly
 * TC_BUILD_LIMIT_MINUTES — so the recommendation targets a shorter build than that.
 */
export const TARGET_BUILD_MINUTES = 2 * 60;

/** Estimated build time at or above this is flagged: a slow task could hit the kill. */
export const BUILD_TIME_WARNING_MINUTES = TC_BUILD_LIMIT_MINUTES / 2;

/**
 * The orchestrator uses the same standard limits; keep the two implementations in step.
 */
export interface BatchLimits {
  minutesPerTask: number;
  maxTasksPerBatch: number;
  maxParallelBuilds: number;
  targetBuildMinutes: number;
  warnAtBuildMinutes: number;
}

export const STANDARD_LIMITS: BatchLimits = {
  minutesPerTask: MINUTES_PER_TASK,
  maxTasksPerBatch: MAX_TASKS_PER_BATCH,
  maxParallelBuilds: MAX_PARALLEL_TC_BUILDS,
  targetBuildMinutes: TARGET_BUILD_MINUTES,
  warnAtBuildMinutes: BUILD_TIME_WARNING_MINUTES,
};


export function maxTasksPerRun(limits: BatchLimits): number {
  return limits.maxTasksPerBatch * limits.maxParallelBuilds;
}

export interface BuildBounds {
  /** Fewest builds that keep every batch within `MAX_TASKS_PER_BATCH`. */
  min: number;
  /** Most builds that keep every batch at `MIN_TASKS_PER_BATCH` or more. */
  max: number;
  recommended: number;
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value));
}

/**
 * The build counts a run of `tasks` may choose between. `min` wins any conflict with
 * `max` — a run smaller than `MIN_TASKS_PER_BATCH` cannot fill even one batch of that
 * size, and refusing to run it would be worse than one undersized batch.
 */
export function buildBounds(tasks: number, limits: BatchLimits = STANDARD_LIMITS): BuildBounds {
  const min = Math.max(1, Math.ceil(tasks / limits.maxTasksPerBatch));
  const max = Math.max(min, Math.min(limits.maxParallelBuilds, Math.floor(tasks / MIN_TASKS_PER_BATCH)));
  const targetTasksPerBatch = limits.targetBuildMinutes / limits.minutesPerTask;
  return { min, max, recommended: clamp(Math.ceil(tasks / targetTasksPerBatch), min, max) };
}

/**
 * The largest batch the orchestrator will cut, which is the one that decides whether
 * the run fits in a build: it spreads the remainder one task per batch
 * (OrchestratorService.partitionIntoBatches), so the biggest is the rounded-up share.
 */
export function largestBatchSize(tasks: number, builds: number): number {
  if (builds <= 0) return tasks;
  return Math.ceil(tasks / builds);
}

/** Wall clock of the longest build, which is how long the whole run takes. */
export function estimatedBuildMinutes(tasks: number, builds: number, limits: BatchLimits = STANDARD_LIMITS): number {
  return largestBatchSize(tasks, builds) * limits.minutesPerTask;
}

/** "≈2h", "≈1h 40m", "≈30m" — an estimate this rough has no business showing minutes. */
export function formatEstimate(minutes: number): string {
  const rounded = Math.round(minutes / 10) * 10;
  const hours = Math.floor(rounded / 60);
  const mins = rounded % 60;
  if (hours === 0) return `≈${mins}m`;
  return mins === 0 ? `≈${hours}h` : `≈${hours}h ${mins}m`;
}

export interface ValidationSplit {
  /** Pending tasks in the dataset, or null while that is unknown. */
  available: number | null;
  /** Most tasks this run may take on, given the dataset and the per-run limit. */
  cap: number;
  tasks: number;
  bounds: BuildBounds;
  builds: number;
  /** Tasks in the largest batch the run will cut. */
  batch: number;
  /** Estimated wall clock of the longest build. */
  minutes: number;
  /** What the split was cut with, so the estimate can be judged against the same numbers. */
  limits: BatchLimits;
}

/**
 * What a validation run will actually be, from what the launcher was left holding.
 *
 * Every number is re-derived rather than written back into the form, because the two
 * inputs move underneath it: the dataset decides the task ceiling and only answers
 * after the dialog has opened, and the task count decides which build counts are even
 * legal. A preset default, or a re-run of a larger run, then corrects itself here
 * instead of going out as a request the orchestrator refuses.
 */
export function resolveValidationSplit(chosen: {
  availablePending: number | null;
  tasks: number;
  /** null until the user picks one: the recommendation. */
  builds: number | null;
  /** Those of the preset's agent profile; standard when left out. */
  limits?: BatchLimits;
}): ValidationSplit {
  const limits = chosen.limits ?? STANDARD_LIMITS;
  const runCap = maxTasksPerRun(limits);
  const cap = Math.max(1, Math.min(runCap, chosen.availablePending ?? runCap));
  const tasks = Math.max(1, Math.min(chosen.tasks, cap));
  const bounds = buildBounds(tasks, limits);
  const builds = chosen.builds === null ? bounds.recommended : clamp(chosen.builds, bounds.min, bounds.max);
  return {
    available: chosen.availablePending,
    cap,
    tasks,
    bounds,
    builds,
    batch: largestBatchSize(tasks, builds),
    minutes: estimatedBuildMinutes(tasks, builds, limits),
    limits,
  };
}
