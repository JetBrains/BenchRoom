import { DEFAULT_PRESET_NAME, runKind, type Collection, type CollectionTarget, type PipelineRun } from "../api/types";
import type { ConfigForm } from "./config";
import { DEFAULT_RUN_DEFAULTS } from "./settings";
import { MAX_TASKS_PER_RUN } from "./validationBatching";

export type RunType = "search" | "validation" | "both";
export type Mode = "filters" | "specific";

/**
 * Whether a stored task count means "however many the dataset has pending". Presets
 * hold that as null, and ones saved before the count became a required number hold
 * it as the 0 the field used to accept — which is no longer a count a run can carry.
 * Either way it seeds the launcher with the per-run maximum, which the dataset's own
 * pending count then trims down to what it really has.
 */
export function meansAllPending(maxTasksToValidate: number | null): boolean {
  return maxTasksToValidate == null || maxTasksToValidate < 1;
}

/** A stored task count as a number the launcher can hold. */
export function seededTaskCount(stored: number | null): number {
  const count = stored ?? 0;
  return meansAllPending(count) ? MAX_TASKS_PER_RUN : count;
}

/** Everything the New-run dialog holds that isn't part of the config itself. */
export interface Launch {
  type: RunType;
  presetId: string;
  presetName: string;
  /** Set when the settings were copied from a run rather than loaded from a preset. */
  fromRunId?: string;
  /** The dataset name shown in the field, as typed or as picked from the list. */
  collectionTag: string;
  /**
   * The dataset picked from the list, which is the only way to reach one that belongs to
   * someone else. Typing clears it: a typed name only ever means the caller's own dataset.
   * Validation requires it.
   */
  collectionId: string | null;
  repoMode: Mode;
  changeMode: Mode;
  specificRepos: string[];
  /** The repositories a built-in preset filled in: a preset loaded over them while unchanged takes them out again. */
  builtInTarget?: string[];
  specificPrNumbers: string[];
  specificCommits: string[];
  maxTasksToFind: number;
  /**
   * A concrete count, never "all": it is the number the build slider was bounded
   * against, and re-deriving "all" on the backend could disagree with it. The dataset's
   * pending count trims it, and the field's own button fills in the largest it allows.
   */
  maxTasksToValidate: number;
  /**
   * The tasks a validation run takes, by instance id, when the user chose them; null when it takes
   * `maxTasksToValidate` of the dataset's pending tasks instead.
   */
  chosenTaskIds: string[] | null;
  /** null until the user moves the slider, which keeps it on the recommendation. */
  maxParallelTeamCityBuilds: number | null;
  /**
   * Whether validation takes over the result of a task already accepted under the same strategy.
   * Off, every pending task is validated from scratch.
   */
  reuseExistingTasks: boolean;
  advVal: boolean;
  edited: boolean;
}

/** The launch fields a run carries; the rest describe the dialog, not the run. */
export type LaunchFromRun = Omit<Launch, "presetId" | "presetName" | "advVal" | "edited">;

/**
 * Re-running has to reproduce the run, so every parameter comes off the run
 * itself. Falling back to the launcher defaults is only for the halves a run
 * doesn't have — a search run carries no validation parameters, and vice versa.
 */
export function launchFromRun(run: PipelineRun): LaunchFromRun {
  const p = run.parameters;
  const v = p?.validationParameters;
  const repos = p?.specificRepoIdentifiers ?? [];
  const prNumbers = p?.specificPrNumbers ?? [];
  const commits = p?.specificCommitHashes ?? [];
  return {
    type: runKind(run) === "VALIDATION" ? "validation" : "search",
    fromRunId: run.id,
    // Loading a run picks its dataset, as clicking it in the list would: re-running goes
    // back to the very dataset the run wrote to, whoever owns it.
    collectionTag: run.collection.tag,
    collectionId: run.collection.id,
    repoMode: repos.length > 0 ? "specific" : "filters",
    changeMode: prNumbers.length > 0 || commits.length > 0 ? "specific" : "filters",
    specificRepos: repos,
    specificPrNumbers: prNumbers.map(String),
    specificCommits: commits,
    maxTasksToFind: p?.searchParameters?.maxTasksToFind ?? DEFAULT_RUN_DEFAULTS.maxTasksToFind,
    // Runs predating the task-count limits stored "all pending" as null, which re-runs
    // as the most the dataset can still give.
    maxTasksToValidate: seededTaskCount(v ? v.maxTasksToValidate : DEFAULT_RUN_DEFAULTS.maxTasksToValidate),
    maxParallelTeamCityBuilds: v?.maxParallelTeamCityBuilds ?? null,
    chosenTaskIds: null,
    reuseExistingTasks: p?.reuseExistingTasks ?? true,
  };
}

/** Tasks chosen from one dataset mean nothing in another, so a patch that changes the dataset empties the choice. */
export function patchLaunch(launch: Launch, patch: Partial<Launch>): Launch {
  const next = { ...launch, ...patch };
  const datasetChanged = next.collectionId !== launch.collectionId;
  return datasetChanged && next.chosenTaskIds && !("chosenTaskIds" in patch) ? { ...next, chosenTaskIds: [] } : next;
}

/**
 * Where a search writes. A picked dataset is used as picked. A typed name means the caller's own
 * dataset of that name if they have one — the orchestrator refuses to create a second — and a new
 * one otherwise, even when someone else's dataset shares the name.
 */
export function searchCollectionTarget(
  launch: Pick<Launch, "collectionTag" | "collectionId">,
  collections: Collection[],
  myEmail: string | null,
): CollectionTarget {
  if (launch.collectionId) return { type: "use_existing", collectionId: launch.collectionId };
  const name = launch.collectionTag.trim();
  const own = collections.find((c) => c.tag === name && c.ownerEmail === myEmail);
  return own ? { type: "use_existing", collectionId: own.id } : { type: "create_new", collectionTag: name };
}

/**
 * A dialog's filled-in state, lifted out so it can outlive the dialog. Leaving to
 * paste a token would otherwise discard a form the user may have spent minutes on.
 */
export interface LaunchDraft {
  form: ConfigForm;
  launch: Launch;
}

/**
 * The preset named [DEFAULT_PRESET_NAME], the oldest when several owners have one. Undefined when there is none, also
 * when the presets could not be fetched: the dialog then starts from the built-in defaults, not from whichever preset
 * the orchestrator happens to list first.
 */
export function startingPreset<P extends { name: string; createdAt: string }>(presets: P[]): P | undefined {
  return presets.filter((p) => p.name === DEFAULT_PRESET_NAME).sort((a, b) => a.createdAt.localeCompare(b.createdAt))[0];
}
