import type { Collection, PipelineRun } from "../api/types";

// Which datasets exist and what has been run against them. (The neighbouring
// dataset.ts is about the SWE-bench *file* a dataset downloads as — unrelated.)

export interface DatasetSummary {
  collection: Collection;
  runs: number;
  /** createdAt of the most recent run that wrote here; the collection's own if none has. */
  latest: string;
}

/**
 * Datasets come from /collections, so one that no run has touched recently still
 * shows up; [runs] are only counted over the runs handed in. Newest first.
 */
export function summarizeDatasets(collections: Collection[], runs: PipelineRun[]): DatasetSummary[] {
  const summaries = new Map<string, DatasetSummary>(
    collections.map((c) => [c.id, { collection: c, runs: 0, latest: c.createdAt }]),
  );
  for (const run of runs) {
    const summary = summaries.get(run.collection.id);
    // A run whose collection isn't in the list: the two requests raced a new dataset.
    if (!summary) continue;
    summary.runs += 1;
    if (run.createdAt > summary.latest) summary.latest = run.createdAt;
  }
  return [...summaries.values()].sort((a, b) => (a.latest < b.latest ? 1 : a.latest > b.latest ? -1 : 0));
}
