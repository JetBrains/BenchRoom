import { api } from "../api/client";
import { runKind, type PipelineRun, type TaskInstanceStats, type TaskInstanceSummary } from "../api/types";

/**
 * Where the task list of a run that owns no validation batch comes from. A search run lists the
 * tasks it found. One started before those were recorded has nothing of its own to list, and its
 * dataset would pass every other run's tasks off as its own, so it gets no list at all.
 */
export type UnbatchedTaskScope = "found" | "dataset" | "untracked";

export function unbatchedTaskScope(run: PipelineRun): UnbatchedTaskScope {
  if (runKind(run) !== "SEARCH") return "dataset";
  return run.tracksFoundTasks ? "found" : "untracked";
}

export function fetchUnbatchedTaskPage(
  run: PipelineRun,
  scope: UnbatchedTaskScope,
  count: number,
): Promise<TaskInstanceSummary[]> {
  switch (scope) {
    case "found":
      return api.getSearchRunTaskPage(run.id, count);
    case "dataset":
      return api.getCollectionTaskPage(run.collection.id, count);
    case "untracked":
      return Promise.resolve([]);
  }
}

export function fetchUnbatchedTaskStats(run: PipelineRun, scope: UnbatchedTaskScope): Promise<TaskInstanceStats | null> {
  switch (scope) {
    case "found":
      return api.getSearchRunTaskStats(run.id);
    case "dataset":
      return api.getCollectionTaskStats(run.collection.id);
    case "untracked":
      return Promise.resolve(null);
  }
}
