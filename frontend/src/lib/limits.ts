// Upper bounds for the numeric run settings. Two of them mirror the backend or
// the machines underneath, the rest are "no one means this" guards — a stray zero
// in a search cap has already produced a run for 100,000,000 tasks.
//
// The two validation bounds are the orchestrator's own, not guesses: it refuses a
// run outside them. lib/validationBatching.ts derives the tighter per-run bounds
// the launcher actually offers, which depend on how many tasks the run has.

import { MAX_PARALLEL_TC_BUILDS, MAX_TASKS_PER_RUN } from "./validationBatching";

export interface Range {
  min: number;
  max: number;
}

export const LIMITS: Record<string, Range> = {
  /** Tasks a single search run may collect. */
  maxTasksToFind: { min: 1, max: 1_000 },
  /** Tasks one validation run may take on. 0 is a preset default meaning "however
   *  many the dataset has pending", which the run itself still resolves to a count
   *  no larger than this maximum. */
  maxTasksToValidate: { min: 0, max: MAX_TASKS_PER_RUN },
  /** Concurrent validation builds, for a run large enough to fill them. */
  maxParallelTeamCityBuilds: { min: 1, max: MAX_PARALLEL_TC_BUILDS },
  /** How far back changes may be searched. The backend turns this into
   *  `now - months * 30 days` with no special case for 0, so 0 puts the cutoff at
   *  "now" and every PR/commit is filtered out — hence a floor of one month. */
  codeChangeCutoffMonths: { min: 1, max: 120 },
  maxDockerRepairAttempts: { min: 0, max: 10 },
};
