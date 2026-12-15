// Types mirror the orchestrator backend models. Field names are verbatim from the
// wire format. Two casing conventions coexist and are intentional:
//   - Top-level run/preset objects use camelCase (kotlinx serializes Kotlin names).
//   - Task instances and nested config sections use snake_case (@SerialName).
// See src/lib/config.ts for how a preset's snake/camel sections are normalised.

// ---- Enums ----

export type ValidationJobStatus =
  | "PENDING"
  | "QUEUED"
  | "RUNNING"
  | "SUCCESS"
  | "FAILED"
  | "CANCELLED"
  // Predates status tracking: only TeamCity knows how it ended.
  | "UNKNOWN";

// Where a run's TeamCity builds are, derived server-side from the newest build of each batch.
export type RunStatus = "NOT_STARTED" | "QUEUED" | "RUNNING" | "FINISHED" | "FAILED" | "STOPPED" | "UNKNOWN";

// The lifecycle status of a single mined task. This is the one signal that
// actually moves as workers process a collection, so run progress is derived
// from counts of these (see RunDetail).
export type TaskStatus = "PENDING" | "RUNNING" | "SUCCESS" | "FAILED";

// ---- Runs / collections ----

// `tag` is the dataset's name and the only handle the UI shows; `id` is what the
// orchestrator joins on internally and what this client passes back to it. Both
// endpoints that name a dataset take either, so `tag` is enough for a user.
export interface Collection {
  id: string;
  tag: string;
  ownerEmail: string;
  createdAt: string;
  updatedAt: string;
}

export interface SearchParameters {
  maxTasksToFind: number;
}

export interface ValidationParameters {
  maxTasksToValidate: number | null;
  maxParallelTeamCityBuilds: number | null;
}

export interface PipelineRunParameters {
  presetName: string;
  searchParameters: SearchParameters | null;
  validationParameters: ValidationParameters | null;
  specificCommitHashes: string[];
  specificPrNumbers: number[];
  specificRepoIdentifiers: string[];
  // Absent on runs predating the setting, which all reused existing tasks.
  reuseExistingTasks?: boolean;
}

export interface PipelineRun {
  id: string;
  collection: Collection;
  parameters: PipelineRunParameters | null;
  // Email of the user who started the run.
  ownerEmail: string;
  // False for validation runs, and for search runs started before the tasks a run finds were
  // recorded against it: those can only be seen in their dataset. Absent from older servers.
  tracksFoundTasks?: boolean;
  createdAt: string;
  updatedAt: string;
  // Present on every run the API serves; optional because older servers omit it.
  status?: RunStatus;
}

export interface ValidationJob {
  id: string;
  pipelineRunId: string;
  // Backend misnomer: this actually carries the validation *batch* id.
  taskInstanceId: string | null;
  status: ValidationJobStatus;
  createdAt: string;
  updatedAt: string;
  errorMessage: string | null;
  // Link to the build in the TeamCity web UI; null when TeamCity is disabled.
  webUrl: string | null;
}

export interface StartRunResponse {
  pipelineRunId: string;
  collectionId: string;
  launchedBuildIds: string[];
  batchIds: string[];
  failedBuildConfigIds: string[];
  message: string | null;
}

// ---- Task instances (snake_case wire shape) ----

export interface TestSuite {
  name: string;
  executionCommand?: string | null;
  testCompilationCommand?: string | null;
}

/** Lightweight task-table response; content is available from getTaskInstance. */
export interface TaskInstanceSummary {
  instance_id: string;
  repo: string;
  change_id: string;
  is_commit: boolean;
  status: TaskStatus;
}

export interface TaskInstance {
  instance_id: string;
  status: TaskStatus;
  // PR number as a string when is_commit is false; commit ref otherwise.
  change_id: string;
  repo: string;
  base_commit: string;
  patch: string;
  test_patch?: string | null;
  problem_statement: string;
  hints_text?: string | null;
  tags?: string[] | null;
  created_at: string;
  issue_numbers?: string[] | null;
  FAIL_TO_PASS?: TestSuite[] | null;
  PASS_TO_PASS?: TestSuite[] | null;
  dockerfile_content?: string | null;
  image_url?: string | null;
  post_clone_script?: string | null;
  post_clone_script_name?: string | null;
  url?: string | null;
  http_url?: string | null;
  ssh_url?: string | null;
  is_commit?: boolean | null;
  version?: string | null;
  attempt?: number;
}

// ---- Presets (a.k.a. configs) ----

// A preset's nested sections are large and section-specific. They round-trip
// through src/lib/config.ts, so they're kept loose here.
export type ConfigSection = Record<string, unknown>;

// The sections presets and run configs are made of.
export interface ConfigSections {
  main?: ConfigSection;
  // GET responses use camelCase section keys...
  commitSearch?: ConfigSection;
  prSearch?: ConfigSection;
  repoSearch?: ConfigSection;
  taskGeneration?: ConfigSection;
  executionValidation?: ConfigSection;
  docker?: ConfigSection;
}

export interface Preset extends ConfigSections {
  id: string;
  name: string;
  description: string | null;
  // Email of the creating user.
  ownerEmail: string;
  createdAt: string;
  updatedAt: string;
  [key: string]: unknown;
}

// A preset the backend builds from its shipped preset files (GET /presets/built-in): `default`, or one for
// a kind of repository whose settings the editor cannot set, e.g. another preset. Not stored, so it has no id.
export interface BuiltInPreset extends ConfigSections {
  name: string;
  description: string;
  // Where a search from it looks (its run.json's specific_repo_identifiers), e.g. owner/repository. A preset holds
  // no target, so it comes next to the sections.
  specificRepoIdentifiers: string[];
}

// A new run starts from the stored preset of this name (startingPreset), or from the built-in one when there is none.
// A new preset always starts from the built-in one.
export const DEFAULT_PRESET_NAME = "default";

export type RunConfigType = "search" | "validation" | "search_validate";

// The immutable config a run executes with (GET /runs/{id}/config): the sections it was started with,
// merged with its run parameters. It carries only the sections its run type needs.
export interface RunConfig extends ConfigSections {
  type: RunConfigType;
  id: string;
  name: string;
  description: string | null;
  createdAt: string;
  updatedAt: string;
}

// ---- Run request payloads ----

// Per-request credentials. Never persisted in a preset; stored client-side and attached per run.
export interface RunEnvParameters {
  // Required by search runs whose vcs or issue system is GitHub.
  githubToken: string;
  // Required by every run; configure the LiteLLM-compatible service endpoint explicitly.
  litellmToken: string;
  litellmBaseUrl: string;
  // Required by search runs whose issue system is YouTrack.
  youtrackToken: string;
  // Everything below overrides what the TeamCity build configuration holds; blank keeps that.
  jiraToken: string;
}

export interface StartSearchRunRequest {
  collectionTarget: CollectionTarget;
  presetName: string;
  // Full inline settings; with `config` absent the backend copies the named preset.
  config?: Record<string, unknown>;
  maxTasksToFind: number;
  specificCommitHashes?: string[];
  specificPrNumbers?: number[];
  specificRepoIdentifiers?: string[];
  envParameters?: RunEnvParameters;
}

/**
 * The dataset a search writes to. `create_new` is refused with a 409 when the caller already owns a
 * dataset of that name: an existing one is only ever addressed by id.
 */
export type CollectionTarget =
  | { type: "use_existing"; collectionId: string }
  | { type: "create_new"; collectionTag: string };

/** Which of the dataset's tasks a validation run takes; without a `count`, as many as are pending. */
export type ValidationTasks =
  | { type: "first_pending"; count?: number }
  | { type: "chosen"; taskInstanceIds: string[] };

export interface StartValidationRunRequest {
  collectionId: string;
  presetName: string;
  config?: Record<string, unknown>;
  tasks?: ValidationTasks;
  maxParallelTeamCityBuilds?: number;
  envParameters?: RunEnvParameters;
  /**
   * Complete a task already accepted under the same strategy, in any dataset, with that result
   * instead of validating it again.
   */
  reuseExistingTasks?: boolean;
}

// Body of the restart/resume routes: BenchRoom never stores tokens, so new builds need them again.
export interface BuildControlRequest {
  envParameters?: RunEnvParameters;
}

export interface StoppedBuildsResponse {
  stopped: number;
}

export interface LaunchedBuildsResponse {
  launchedBuildIds: string[];
}

export interface CreateCollectionRequest {
  tag: string;
}

export interface UpdateCollectionTagRequest {
  newTag: string;
}

// ---- Derived helpers ----

export type RunKind = "SEARCH" | "VALIDATION" | "UNKNOWN";

export function runKind(run: PipelineRun): RunKind {
  if (run.parameters?.searchParameters) return "SEARCH";
  if (run.parameters?.validationParameters) return "VALIDATION";
  return "UNKNOWN";
}

// The authenticated caller as the backend sees it (GET /api/me).
export interface MeResponse {
  email: string;
  role: "USER" | "ADMIN";
}

// GET /api/collections/{id}/dataset/harbor-check — the accepted tasks that cannot be Harbor tasks.
// The Harbor download is only offered when there are none.
export interface UnconvertibleTask {
  instanceId: string;
  reason: string;
}

export interface HarborExportCheckResponse {
  unconvertible: UnconvertibleTask[];
}

// GET /api/task-instances/{collection|batch|search-run}/{id}/stats — tallies computed in SQL, so the UI
// never downloads task rows just to count them.
export interface TaskInstanceStats {
  total: number;
  pending: number;
  running: number;
  success: number;
  failed: number;
  projects: number;
}
