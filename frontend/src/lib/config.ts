import type { Preset, RunConfig, BuiltInPreset } from "../api/types";
import { LANGUAGE_BUILD_FILES, LANGUAGE_EXTENSIONS, LANGUAGES, findLanguage, type Language } from "./languages";
import { LIMITS } from "./limits";

// The preset editor is driven by these definitions. Unlike the design mockup
// (whose ids were cosmetic), every `field`/`key` here is the VERBATIM backend
// JSON name, so building the request payload is a faithful projection and the
// values actually persist. This is also where the current UI's bugs are fixed:
//   - repo dependency list uses has_all_dependencies (not "dependencies")
//   - run-level / quality-gate keys the backend ignores are simply never sent.

// No filter parameter in the backend model is an enum — they are all Boolean, Int,
// String or List<String> with no validation — so there is deliberately no closed
// "select" kind here. "text" / "tags" / "groups" accept any value and treat
// `options` as suggestions only.
export type ParamKind = "text" | "textarea" | "select" | "number" | "tags" | "groups";

export interface FilterParamDef {
  key: string;
  label: string;
  kind: ParamKind;
  options?: string[];
  placeholder?: string;
  hint?: string;
  width?: number;
  /** Upper bound for `kind: "number"`. Values above it can't be entered. */
  max?: number;
  /**
   * Lower bound for `kind: "number"`, for params where the values below it are degenerate
   * rather than merely strict — a 0 `max_files` rejects every change, it does not relax.
   */
  min?: number;
  /** Nullable on the backend: an empty input is sent as null rather than 0 / "". */
  optional?: boolean;
  /** Shown instead of `hint` when the value is empty while the filter is on. */
  warnWhenEmpty?: string;
  /** For `kind: "select"`: the text shown for an option, when it should differ from the stored value. */
  optionLabel?: (value: string) => string;
}

export interface FilterDef {
  field: string;
  label: string;
  desc: string;
  advanced?: boolean;
  params?: FilterParamDef[];
  /**
   * Shown once when the filter is on and *every* param is empty. Distinct from a param's
   * `warnWhenEmpty`: on a filter whose lists are alternatives, filling one and leaving the
   * other empty is the normal case, so a per-param warning would cry wolf.
   */
  warnWhenAllEmpty?: string;
  /** Replaces the default "every param empty" test, for bounds that are wide rather than blank. */
  inertWhen?: (state: FilterState) => boolean;
  /** The VCSs that can evaluate the filter; every one when absent. Elsewhere it is hidden and always sent off. */
  vcs?: readonly Vcs[];
  /** The list params a repository language suggests, applied when the language changes; null when it has none. */
  suggest?: (language: Language) => Record<string, string[]> | null;
  /** Params that depend on the repository language but have no suggestion, so a language change flags them for review. */
  reviewOnLanguageChange?: string[];
}

export type Vcs = (typeof VCS_IDS)[number];

export const VCS_LABELS: Record<Vcs, string> = { GITHUB: "GitHub" };

const GITHUB_ONLY: readonly Vcs[] = ["GITHUB"];

const EXT_OPTS = LANGUAGE_EXTENSIONS;

// Every list below is a *suggestion* catalog, never a constraint: the backend types
// each of these params as a free-form String / List<String> with no validation, so
// the inputs stay open (see ParamKind). Common choices come first, then the rest of
// what the backend knows about.
const LANGUAGE_OPTS = LANGUAGES.map((l) => l.name);
const TOPIC_OPTS = [
  "security", "database", "web", "compiler", "android", "cli", "build-tool",
  "framework", "kubernetes", "machine-learning", "testing",
];
const BUILD_FILE_OPTS = [
  ...new Set(["build.gradle.kts", "build.gradle", "settings.gradle.kts", "settings.gradle", "pom.xml", ...LANGUAGE_BUILD_FILES]),
];
const DEPENDENCY_OPTS = [
  "org.springframework.boot:spring-boot", "io.ktor:ktor-server-core",
  "org.jetbrains.exposed:exposed-core", "com.google.guava:guava",
  "org.junit.jupiter:junit-jupiter", "org.hibernate:hibernate-core",
];
const PARENT_DEPENDENCY_OPTS = [
  "org.springframework.boot:spring-boot-starter-parent", "com.fasterxml.jackson:jackson-bom", "org.apache:apache",
];
const CONTENT_PATTERN_OPTS = ["org\\.springframework", "junit", "kotlin\\(\"jvm\"\\)", "java-library", "mavenCentral\\(\\)"];

// Repeated across both build-file lists of contains_file_filter.
const FILE_SUFFIX_HINT = "Path suffixes, case-sensitive — matches at any depth. Any value is allowed.";
const DEPENDENCY_HINT = "Regular expressions. Gradle: matched against the build files; Maven: against group:artifact[:version].";
const DEPENDENCY_EXAMPLE_HINT = `${DEPENDENCY_HINT} Example: ${DEPENDENCY_OPTS[0]} — click the box for more.`;

export const REPO_FILTERS: FilterDef[] = [
  {
    field: "language_filter",
    label: "Language",
    desc: "Primary repository language",
    params: [
      {
        key: "language",
        label: "Language",
        kind: "text",
        options: LANGUAGE_OPTS,
        placeholder: "e.g. Kotlin",
        hint: "Any language GitHub search accepts, case-insensitive. Names with a space are not supported.",
        warnWhenEmpty: "Required while this filter is on — an empty language breaks the search query.",
        width: 200,
      },
    ],
  },
  { field: "english_language_filter", label: "English only", desc: "Repository description is written in English", advanced: true },
  {
    field: "star_count_filter",
    label: "Star count",
    desc: "Popularity window",
    vcs: GITHUB_ONLY,
    params: [
      { key: "min_stars", label: "Min stars", kind: "number", max: 1_000_000 },
      { key: "max_stars", label: "Max stars", kind: "number", optional: true, max: 1_000_000, hint: "Empty = no upper bound" },
    ],
    // A zero floor with no ceiling is `stars:>=0`. Either bound alone is a real window.
    warnWhenAllEmpty: "No bounds — every repository passes.",
    inertWhen: (s) => num(s.min_stars, 0) <= 0 && isEmptyParam(s.max_stars),
  },
  { field: "is_archived_filter", label: "Exclude archived", desc: "Skip archived repositories" },
  {
    field: "contains_file_filter",
    label: "Contains files",
    desc: "Files that must be present in the repository",
    advanced: true,
    // Both lists empty is a pass-through: ContainsFileFilter returns true.
    warnWhenAllEmpty: "Both lists empty — every repository passes.",
    suggest: (l) => (l.buildFiles ? { contains_all_files: l.buildFiles.all, contains_at_least_one_files: l.buildFiles.atLeastOne } : null),
    params: [
      { key: "contains_all_files", label: "All of", kind: "tags", options: BUILD_FILE_OPTS, placeholder: "e.g. pom.xml", hint: FILE_SUFFIX_HINT },
      { key: "contains_at_least_one_files", label: "At least one of", kind: "tags", options: BUILD_FILE_OPTS, placeholder: "e.g. build.gradle", hint: FILE_SUFFIX_HINT },
    ],
  },
  {
    field: "has_dependency_filter",
    label: "Has dependency",
    desc: "Declared in the build files",
    advanced: true,
    // Both lists empty is a pass-through (HasDependencyFilter returns true), which looks
    // like a configured filter but constrains nothing.
    warnWhenAllEmpty: "Both lists empty — every repository passes.",
    reviewOnLanguageChange: ["has_all_dependencies", "has_at_least_one_dependencies"],
    params: [
      { key: "has_all_dependencies", label: "All of", kind: "tags", options: DEPENDENCY_OPTS, placeholder: "group:artifact", hint: DEPENDENCY_EXAMPLE_HINT },
      { key: "has_at_least_one_dependencies", label: "At least one of", kind: "tags", options: DEPENDENCY_OPTS, placeholder: "group:artifact", hint: DEPENDENCY_HINT },
    ],
  },
  {
    field: "has_parent_dependency_filter",
    label: "Has parent dependency",
    desc: "Maven parent POM — other build systems never match",
    advanced: true,
    warnWhenAllEmpty: "Empty — every repository passes, Maven or not.",
    reviewOnLanguageChange: ["has_at_least_one_parent_dependencies"],
    params: [
      {
        key: "has_at_least_one_parent_dependencies",
        // A project has one parent, so the patterns are alternatives; there is no "all of" list
        // here the way has_dependency_filter has one.
        label: "At least one of",
        kind: "tags",
        options: PARENT_DEPENDENCY_OPTS,
        placeholder: "group:artifact",
        hint: "Regular expressions matched against the root pom.xml parent coordinate.",
      },
    ],
  },
  {
    field: "test_file_count_filter",
    label: "Test files",
    desc: "Minimum number of test files in the repository",
    params: [{ key: "min_test_files", label: "Min test files", kind: "number", min: 1, max: 10_000 }],
  },
  { field: "has_recent_commit_filter", label: "Recent commit activity", desc: "Repository is still maintained" },
  { field: "has_recent_issue_resolving_merged_pr_filter", label: "Recent issue-resolving merged PR", desc: "Issues are linked to merged changes", advanced: true, vcs: GITHUB_ONLY },
  { field: "production_code_filter", label: "Production code", desc: "Skip samples, tutorials and demo projects" },
  {
    field: "topic_filter",
    label: "GitHub topic",
    desc: "Restrict to a topic",
    advanced: true,
    vcs: GITHUB_ONLY,
    params: [
      {
        key: "topic",
        label: "Topic",
        kind: "text",
        options: TOPIC_OPTS,
        placeholder: "e.g. database",
        hint: "Any GitHub topic slug.",
        warnWhenEmpty: "Empty — the filter is applied but has no effect.",
        width: 200,
      },
    ],
  },
  { field: "is_internal_filter", label: "Internal repositories only", desc: "Repositories with GitHub's internal visibility", advanced: true, vcs: GITHUB_ONLY },
  {
    field: "file_content_matches_filter",
    label: "File content matches",
    desc: "Content must match every group; patterns within a group are alternatives",
    advanced: true,
    suggest: (l) => (l.manifests ? { file_path_suffixes: l.manifests } : null),
    reviewOnLanguageChange: ["required_groups"],
    params: [
      {
        key: "file_path_suffixes",
        label: "In files ending with",
        kind: "tags",
        options: BUILD_FILE_OPTS,
        placeholder: "e.g. build.gradle.kts",
        hint: FILE_SUFFIX_HINT,
        // No suffix means no file is read, and the filter rejects a repository it read nothing for.
        warnWhenEmpty: "Empty matches no file, so nothing will pass this filter.",
      },
      {
        key: "required_groups",
        label: "Required groups",
        kind: "groups",
        options: CONTENT_PATTERN_OPTS,
        placeholder: "regex",
        hint: "Regular expressions matched against the files above. Groups are ANDed, patterns within a group ORed — a web-framework group plus a database group keeps only repositories using at least one of each.",
      },
      { key: "max_files_to_read", label: "Max files to read", kind: "number", min: 1, max: 1_000 },
      { key: "max_depth", label: "Max depth", kind: "number", max: 20, hint: "Directory depth, unless a suffix is a full path" },
    ],
  },
];

// Matched with a case-sensitive `path.endsWith(ext)` against each changed file, so
// any suffix works (".kt", "Test.java", "src/main/kotlin/Foo.kt") and the leading
// dot is a convention rather than a requirement.
const EXT_PARAM = (kind: "code" | "test"): FilterParamDef => ({
  key: "file_extensions",
  label: "Extensions",
  kind: "tags",
  options: EXT_OPTS,
  placeholder: "e.g. .kt",
  hint: "Path suffixes, case-sensitive. Any value is allowed.",
  warnWhenEmpty: `Empty matches no ${kind} file, so nothing will pass this filter.`,
});
const suggestExtensions = (l: Language) => ({ file_extensions: l.extensions });

const AI_DIFF_FILTER: FilterDef = {
  field: "ai_diff_filter",
  label: "AI diff filter",
  desc: "A model answers a yes/no question about each change from its title, description and diff",
  advanced: true,
  params: [
    {
      key: "prompt",
      label: "Question",
      kind: "textarea",
      placeholder: "e.g. Does this PR touch spring endpoints?",
      hint: "The change passes when the model answers yes. A no, or an answer that is not yes/no, rejects it.",
      warnWhenEmpty: "Empty — the model has nothing to decide, so nothing would pass this filter.",
    },
    {
      key: "model",
      label: "Model",
      kind: "text",
      placeholder: "Provider model identifier",
      hint: "Model identifiers are supplied by your configured LiteLLM-compatible service; this snapshot has no bundled model catalog.",
      warnWhenEmpty: "Pick a model.",
    },
  ],
};

const EXCLUDED_DIRECTORIES_FILTER: FilterDef = {
  field: "excluded_directories_filter",
  label: "Excluded directories",
  desc: "Skip changes that only touch these directories",
  advanced: true,
  params: [
    {
      key: "directories",
      label: "Directories",
      kind: "tags",
      placeholder: "e.g. community/",
      hint: "Top-level directories of the repository. A change that also touches any other file still passes.",
    },
  ],
};

export const PR_FILTERS: FilterDef[] = [
  { field: "complexity_filter", label: "Complexity", desc: "Upper bound on changed files", params: [{ key: "max_files", label: "Max files", kind: "number", min: 1, max: 1_000 }] },
  { field: "has_code_file_filter", label: "Has code file", desc: "Change touches source files", params: [EXT_PARAM("code")], suggest: suggestExtensions },
  { field: "has_test_file_filter", label: "Has test file", desc: "Change touches test files", params: [EXT_PARAM("test")], suggest: suggestExtensions },
  { field: "issue_resolving_filter", label: "Resolves an issue", desc: "Linked to an issue in the issue system" },
  { field: "fully_resolves_issue_filter", label: "Fully resolves the issue", desc: "Stricter — the issue is closed by this change alone", advanced: true },
  { field: "test_updated_apis_filter", label: "Tests updated APIs", desc: "New tests cover the changed API", advanced: true },
  AI_DIFF_FILTER,
  EXCLUDED_DIRECTORIES_FILTER,
];

export const COMMIT_FILTERS: FilterDef[] = [
  { field: "complexity_filter", label: "Complexity", desc: "Upper bound on changed files", params: [{ key: "max_files", label: "Max files", kind: "number", min: 1, max: 1_000 }] },
  { field: "has_code_file_filter", label: "Has code file", desc: "Commit touches source files", params: [EXT_PARAM("code")], suggest: suggestExtensions },
  { field: "has_test_file_filter", label: "Has test file", desc: "Commit touches test files", params: [EXT_PARAM("test")], suggest: suggestExtensions },
  { field: "issue_resolving_filter", label: "Resolves an issue", desc: "Commit message links an issue" },
  { field: "fully_resolves_issue_filter", label: "Fully resolves the issue", desc: "Stricter — the issue is closed by this commit alone", advanced: true },
  { field: "test_updated_apis_filter", label: "Tests updated APIs", desc: "New tests cover the changed API", advanced: true },
  { field: "has_single_parent_filter", label: "Single parent", desc: "Skip merge commits" },
  AI_DIFF_FILTER,
  EXCLUDED_DIRECTORIES_FILTER,
];

// Additional task-generation checks shown in the design. Only fetch_version is
// stored in a preset today; the rest are applied at the pipeline level and are
// surfaced read-only in the editor (see PresetEditor).
export const PIPELINE_QUALITY_CHECKS: { label: string; desc: string }[] = [
  { label: "Tests present", desc: "Task must ship failing tests" },
  { label: "Test commands present", desc: "Build system exposes a runnable test command" },
  { label: "AI problem statement", desc: "Generate the problem statement from the issue and diff" },
  { label: "Add issue tags", desc: "Copy issue labels onto the task" },
  { label: "Execute test commands", desc: "Run the tests during generation, not only during validation" },
];

export interface MountRow {
  machine_path: string;
  container_path: string;
  create_if_not_exists: boolean;
  // Not editable here: kept as loaded, so saving does not turn a volume mount into a bind mount.
  type?: string;
}

export interface MountPreset {
  v: string;
  label: string;
  machine_path: string;
  container_path: string;
}

export const MOUNT_CATALOG: MountPreset[] = [
  { v: "gradle-dists", label: "Gradle wrapper dists", machine_path: "build/exec-validation/.gradle/wrapper/dists", container_path: "/root/.gradle/wrapper/dists" },
  { v: "gradle-caches", label: "Gradle caches", machine_path: "build/exec-validation/.gradle/caches", container_path: "/root/.gradle/caches" },
  { v: "m2", label: "Maven repository", machine_path: "build/exec-validation/.m2/repository", container_path: "/root/.m2/repository" },
  { v: "pip", label: "pip cache", machine_path: "build/exec-validation/.cache/pip", container_path: "/root/.cache/pip" },
  { v: "npm", label: "npm cache", machine_path: "build/exec-validation/.npm", container_path: "/root/.npm" },
  { v: "gomod", label: "Go module cache", machine_path: "build/exec-validation/go/pkg/mod", container_path: "/root/go/pkg/mod" },
];

// ---- Enum option lists (verbatim backend values) ----
export const CODE_CHANGE_TYPES = ["PR", "COMMIT"] as const;

// The search keeps changes whose creation date (a PR's opening, a commit's commit date) falls inside
// the window; changes named in a run bypass it.
export const CUTOFF_LABEL = "Tasks from last";
export const VCS_IDS = ["GITHUB"] as const;
export const ISSUE_SYSTEMS = ["GITHUB", "YOUTRACK", "JIRA"] as const;
export const DEFAULT_JIRA_URL = "https://issues.apache.org/jira/";
export const CLONE_METHODS = ["HTTP", "SSH"] as const;
export const VALIDATION_STRATEGIES = ["SWE_BENCH", "BUILDABLE_CHECK"] as const;
export const REGISTRY_CREDENTIALS = ["GAR"] as const;
export type RegistryCredentials = (typeof REGISTRY_CREDENTIALS)[number];
export type RegistryTarget = RegistryCredentials | "CUSTOM";
export const REGISTRY_TARGETS: Record<
  RegistryCredentials,
  { image_credentials: RegistryCredentials; image_registry: string; image_path: string }
> = {
  GAR: {
    image_credentials: "GAR",
    image_registry: "example.invalid",
    image_path: "your-project/validation-images",
  },
};

// A run whose registry fields were edited by hand matches neither target and shows as custom.
export function registryTargetOf(v: ValidationForm): RegistryTarget {
  const match = REGISTRY_CREDENTIALS.find((c) => {
    const t = REGISTRY_TARGETS[c];
    return t.image_credentials === v.image_credentials && t.image_registry === v.image_registry && t.image_path === v.image_path;
  });
  return match ?? "CUSTOM";
}

export function repositoryOf(v: Pick<ValidationForm, "image_registry" | "image_path">): string {
  return [v.image_registry.replace(/\/+$/, ""), v.image_path.replace(/^\/+/, "")].filter(Boolean).join("/");
}

// The image is pushed to the repository, whatever the registry says, so a repository saved under another host keeps
// that host as its registry rather than being moved under the saved one.
function splitRepository(registry: string, repository: string): Pick<ValidationForm, "image_registry" | "image_path"> {
  if (repository.startsWith(`${registry}/`)) return { image_registry: registry, image_path: repository.slice(registry.length + 1) };
  const slash = repository.indexOf("/");
  if (slash < 0) return { image_registry: registry, image_path: repository };
  return { image_registry: repository.slice(0, slash), image_path: repository.slice(slash + 1) };
}
export const AGENT_PROFILES = ["STANDARD"] as const;
export const BUILD_PLATFORMS = ["", "linux/amd64", "linux/arm64"] as const;

// ---- Form model ----
export interface FilterState {
  enabled: boolean;
  [param: string]: unknown;
}
export type FilterMap = Record<string, FilterState>;

export interface MainForm {
  code_change_type: (typeof CODE_CHANGE_TYPES)[number];
  code_change_cutoff_months: number;
  vcs: Vcs;
  issue_system: (typeof ISSUE_SYSTEMS)[number];
  youtrack_url: string;
  jira_url: string;
}

export interface ValidationForm {
  clone_method: (typeof CLONE_METHODS)[number];
  validation_strategy: (typeof VALIDATION_STRATEGIES)[number];
  max_docker_repair_attempts: number;
  // COMMIT and COMMIT_AND_PUSH only make sense on a local machine, so orchestrated runs
  // either push to the registry or save nothing.
  push_images: boolean;
  image_credentials: RegistryCredentials;
  image_registry: string;
  // The repository the backend gets is built from the registry and this (repositoryOf), so the two can't disagree.
  image_path: string;
  image_tag: string;
  // Not editable here: set in the preset files and kept as loaded, so saving a preset keeps them.
  cache_housekeeping: Record<string, unknown> | null;
  agent_profile: (typeof AGENT_PROFILES)[number];
  execution_timeout_minutes: number | null;
}

export interface GitCredentialRow {
  host: string;
  username_env: string;
  password_env: string;
}

export interface DockerForm {
  dockerfile_directory: string;
  docker_image_tag: string;
  agent_explanation: string;
  build_platform: string;
  mounts: MountRow[];
  post_clone_script: string;
  is_docker_in_docker: boolean;
  // Not editable here: set in preset files and kept as loaded, so saving a preset keeps them.
  repository_in_image: boolean;
  env_passthrough: string[];
  skip_container_validation: boolean;
  bazel_testlogs: string | null;
  git_credentials: GitCredentialRow[];
}

export interface ConfigForm {
  name: string;
  description: string;
  main: MainForm;
  repo_search: FilterMap;
  pr_search: FilterMap;
  commit_search: FilterMap;
  fetch_version: boolean;
  validation: ValidationForm;
  docker: DockerForm;
  languageSuggestions: LanguageSuggestionState;
}

/**
 * UI state, never sent. Suggestions follow the language only once it is committed (an option picked,
 * Enter pressed or the field left), so typing "Clojure" never applies C's suggestions on the way.
 */
export interface LanguageSuggestionState {
  /** The language field's value when it was last committed. */
  committed: string;
  /** The language whose suggestions the untouched filters were last set to; null when none ever was. */
  applied: string | null;
  /** The language the form was loaded with: the one any pattern without a suggestion was written for. */
  initial: string;
}

function initialLanguageState(language: string): LanguageSuggestionState {
  return { committed: language, applied: findLanguage(language)?.name ?? null, initial: language };
}

// ---- Helpers ----
function asRecord(value: unknown): Record<string, unknown> {
  return value && typeof value === "object" ? (value as Record<string, unknown>) : {};
}
function str(value: unknown, fallback = ""): string {
  return value == null ? fallback : String(value);
}
// `issue_system` is `{provider, url}`. Presets written before that nested it not at all, and the
// flat shape is still what a stored preset can come back as, so both are accepted here.
function readIssueSystem(main: Record<string, unknown>): Pick<MainForm, "issue_system" | "jira_url" | "youtrack_url"> {
  const raw = main.issue_system;
  if (raw !== null && typeof raw === "object") {
    const nested = raw as Record<string, unknown>;
    const provider = str(nested.provider, ISSUE_SYSTEMS[0]) as MainForm["issue_system"];
    return {
      issue_system: provider,
      jira_url: provider === "JIRA" ? str(nested.url) || DEFAULT_JIRA_URL : DEFAULT_JIRA_URL,
      youtrack_url: provider === "YOUTRACK" ? str(nested.url) : "",
    };
  }
  const provider = str(raw, ISSUE_SYSTEMS[0]) as MainForm["issue_system"];
  return {
    issue_system: provider,
    jira_url: provider === "JIRA" ? str(main.jira_url) || DEFAULT_JIRA_URL : DEFAULT_JIRA_URL,
    youtrack_url: provider === "YOUTRACK" ? str(main.youtrack_url) : "",
  };
}
function num(value: unknown, fallback: number): number {
  const n = Number(value);
  return Number.isFinite(n) ? n : fallback;
}
function strArr(value: unknown): string[] {
  return Array.isArray(value) ? value.map((v) => String(v)) : [];
}
function groupArr(value: unknown): string[][] {
  return Array.isArray(value) ? value.map((g) => strArr(g)) : [];
}

// Coerce a loaded filter section into the form's FilterMap, so a filter the section
// lacks still renders: off, with empty params.
function loadFilters(defs: FilterDef[], loaded: Record<string, unknown>): FilterMap {
  const out: FilterMap = {};
  for (const def of defs) {
    const raw = asRecord(loaded[def.field]);
    const state: FilterState = { enabled: Boolean(raw.enabled) };
    for (const p of def.params ?? []) {
      const val = raw[p.key];
      if (p.kind === "number") state[p.key] = p.optional && val == null ? null : num(val, 0);
      else if (p.kind === "tags") state[p.key] = strArr(val);
      else if (p.kind === "groups") state[p.key] = groupArr(val);
      else state[p.key] = str(val);
    }
    out[def.field] = state;
  }
  return out;
}

// Normalise a loaded preset (camelCase sections) into the editable form. The backend sends
// every field, so only a hand-written preset lacks one: it reads as empty, or as the first
// of its options.
export function buildForm(preset: Preset | RunConfig | BuiltInPreset): ConfigForm {
  const main = asRecord(preset.main);
  const exec = asRecord(preset.executionValidation);
  const imageSaving = asRecord(exec.image_saving);
  const registry = asRecord(imageSaving.registry);
  const docker = asRecord(preset.docker);
  const image = asRecord(docker.image);
  const taskGen = asRecord(preset.taskGeneration);
  const mounts = Array.isArray(docker.mounts) ? docker.mounts.map(asRecord) : [];
  const repoSearch = loadFilters(REPO_FILTERS, asRecord(preset.repoSearch));

  return {
    name: preset.name ?? "",
    description: preset.description ?? "",
    main: {
      code_change_type: str(main.code_change_type, CODE_CHANGE_TYPES[0]) as MainForm["code_change_type"],
      code_change_cutoff_months: num(main.code_change_cutoff_months, 0),
      vcs: str(main.vcs, VCS_IDS[0]) as Vcs,
      ...readIssueSystem(main),
    },
    repo_search: repoSearch,
    pr_search: loadFilters(PR_FILTERS, asRecord(preset.prSearch)),
    commit_search: loadFilters(COMMIT_FILTERS, asRecord(preset.commitSearch)),
    fetch_version: Boolean(taskGen.fetch_version),
    validation: {
      clone_method: str(exec.clone_method, CLONE_METHODS[0]) as ValidationForm["clone_method"],
      validation_strategy: str(exec.validation_strategy, VALIDATION_STRATEGIES[0]) as ValidationForm["validation_strategy"],
      max_docker_repair_attempts: num(exec.max_docker_repair_attempts, 0),
      push_images: typeof imageSaving.method === "string" && imageSaving.method.includes("PUSH"),
      image_credentials: str(registry.credentials, REGISTRY_CREDENTIALS[0]) as ValidationForm["image_credentials"],
      ...(registry.repository == null
        ? { image_registry: str(registry.registry), image_path: "" }
        : splitRepository(str(registry.registry), str(registry.repository))),
      image_tag: str(imageSaving.image_tag),
      cache_housekeeping: exec.cache_housekeeping == null ? null : asRecord(exec.cache_housekeeping),
      agent_profile: str(exec.agent_profile, AGENT_PROFILES[0]) as ValidationForm["agent_profile"],
      execution_timeout_minutes: typeof exec.execution_timeout_minutes === "number" ? exec.execution_timeout_minutes : null,
    },
    docker: {
      dockerfile_directory: str(image.dockerfile_directory),
      docker_image_tag: str(image.docker_image_tag),
      agent_explanation: str(image.agent_explanation),
      build_platform: str(image.build_platform),
      mounts: mounts.map((m) => ({
        machine_path: str(m.machine_path),
        container_path: str(m.container_path),
        create_if_not_exists: Boolean(m.create_if_not_exists),
        ...(m.type == null ? {} : { type: String(m.type) }),
      })),
      post_clone_script: str(docker.post_clone_script),
      is_docker_in_docker: Boolean(docker.is_docker_in_docker),
      repository_in_image: Boolean(docker.repository_in_image),
      env_passthrough: strArr(docker.env_passthrough),
      skip_container_validation: Boolean(docker.skip_container_validation),
      bazel_testlogs: docker.bazel_testlogs == null ? null : String(docker.bazel_testlogs),
      git_credentials: (Array.isArray(docker.git_credentials) ? docker.git_credentials.map(asRecord) : []).map((c) => ({
        host: str(c.host),
        username_env: str(c.username_env),
        password_env: str(c.password_env),
      })),
    },
    languageSuggestions: initialLanguageState(str(repoSearch.language_filter?.language)),
  };
}

function emitFilters(defs: FilterDef[], map: FilterMap, vcs: Vcs): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const def of defs) {
    const state = map[def.field] ?? { enabled: false };
    const obj: Record<string, unknown> = { enabled: Boolean(state.enabled) && supportsVcs(def, vcs) };
    for (const p of def.params ?? []) {
      const val = state[p.key];
      const blank = val == null || val === "";
      const lo = p.min ?? 0;
      if (p.kind === "number") obj[p.key] = p.optional && blank ? null : num(val, lo);
      else if (p.kind === "tags") obj[p.key] = strArr(val);
      else if (p.kind === "groups") obj[p.key] = groupArr(val);
      else obj[p.key] = p.optional && blank ? null : str(val);
    }
    out[def.field] = obj;
  }
  return out;
}

function mainPayload(f: ConfigForm): Record<string, unknown> {
  return {
    vcs: f.main.vcs,
    issue_system: f.main.issue_system === "GITHUB"
      ? "GITHUB"
      : {
          provider: f.main.issue_system,
          url: f.main.issue_system === "YOUTRACK" ? f.main.youtrack_url.trim() : f.main.jira_url.trim() || DEFAULT_JIRA_URL,
        },
    code_change_type: f.main.code_change_type,
    // A stored 0 (presets saved while the UI advertised it as "no limit") makes the
    // backend search from `now` and find nothing, so it never goes back out.
    code_change_cutoff_months: Math.max(LIMITS.codeChangeCutoffMonths.min, f.main.code_change_cutoff_months),
    artifacts: null,
  };
}
function execPayload(f: ConfigForm): Record<string, unknown> {
  return {
    clone_method: f.validation.clone_method,
    validation_strategy: f.validation.validation_strategy,
    max_docker_repair_attempts: f.validation.max_docker_repair_attempts,
    image_saving: {
      method: f.validation.push_images ? "PUSH" : "NONE",
      registry: {
        registry: f.validation.image_registry,
        repository: repositoryOf(f.validation),
        credentials: f.validation.image_credentials,
      },
      image_tag: f.validation.image_tag,
    },
    ...(f.validation.cache_housekeeping == null ? {} : { cache_housekeeping: f.validation.cache_housekeeping }),
    agent_profile: f.validation.agent_profile,
    ...(f.validation.execution_timeout_minutes == null ? {} : { execution_timeout_minutes: f.validation.execution_timeout_minutes }),
  };
}
function dockerPayload(f: ConfigForm): Record<string, unknown> {
  return {
    image: {
      dockerfile_directory: f.docker.dockerfile_directory,
      docker_image_tag: f.docker.docker_image_tag,
      agent_explanation: f.docker.agent_explanation.trim() || null,
      build_platform: f.docker.build_platform.trim() || null,
    },
    mounts: f.docker.mounts,
    post_clone_script: f.docker.post_clone_script.trim() || null,
    is_docker_in_docker: f.docker.is_docker_in_docker,
    repository_in_image: f.docker.repository_in_image,
    env_passthrough: f.docker.env_passthrough,
    skip_container_validation: f.docker.skip_container_validation,
    bazel_testlogs: f.docker.bazel_testlogs,
    git_credentials: f.docker.git_credentials,
  };
}

// Full SavePresetRequest body for POST/PUT /presets. Only fields the backend
// persists are included, and no `type`: the request model declares the concrete
// `Search` leaf, which rejects the discriminator that GET responses carry.
export function buildPayload(f: ConfigForm): Record<string, unknown> {
  return {
    name: f.name.trim(),
    description: f.description.trim() || null,
    main: mainPayload(f),
    commit_search: emitFilters(COMMIT_FILTERS, f.commit_search, f.main.vcs),
    pr_search: emitFilters(PR_FILTERS, f.pr_search, f.main.vcs),
    repo_search: emitFilters(REPO_FILTERS, f.repo_search, f.main.vcs),
    task_generation: { fetch_version: f.fetch_version },
    execution_validation: execPayload(f),
    docker: dockerPayload(f),
  };
}

// Search-run inline config: search sections only (no validation/docker).
export function searchRunConfig(f: ConfigForm): Record<string, unknown> {
  return {
    main: mainPayload(f),
    commit_search: emitFilters(COMMIT_FILTERS, f.commit_search, f.main.vcs),
    pr_search: emitFilters(PR_FILTERS, f.pr_search, f.main.vcs),
    repo_search: emitFilters(REPO_FILTERS, f.repo_search, f.main.vcs),
    task_generation: { fetch_version: f.fetch_version },
  };
}

// Validation-run inline config: validation + docker only.
export function validationRunConfig(f: ConfigForm): Record<string, unknown> {
  return {
    main: mainPayload(f),
    execution_validation: execPayload(f),
    docker: dockerPayload(f),
  };
}

/** Blank counts as empty, as it does in the backend's `isNotBlank` checks; nested lists recurse. */
export function isEmptyParam(value: unknown): boolean {
  if (value == null) return true;
  if (typeof value === "string") return value.trim() === "";
  if (Array.isArray(value)) return value.every((v) => isEmptyParam(v));
  return false;
}

/**
 * Why a config cannot be saved: a filter is on but configured so it accepts every candidate or
 * rejects every one. Reads the same predicates as the inline hints, so the two cannot disagree.
 *
 * Only `code_change_type`'s own section is checked alongside repo_search. The editor hides the
 * other one, so rejecting on it would block a save with nothing on screen to fix.
 */
/** A `min` is only set where lower values are degenerate, so below it is never a valid setting. */
export function isBelowMin(param: FilterParamDef, value: unknown): boolean {
  return param.min !== undefined && num(value, param.min) < param.min;
}

/**
 * Groups are ANDed and the patterns within one ORed, so a group with no patterns never matches
 * and one empty group is enough to reject every repository. "+ Add group" appends exactly that.
 */
export function groupsProblem(value: unknown): string | null {
  const groups = Array.isArray(value) ? (value as unknown[]) : [];
  const filled = groups.filter((g) => !isEmptyParam(g));
  if (filled.length === 0) return "No patterns — add at least one, or turn the filter off.";
  if (filled.length < groups.length) {
    return "An empty group can never match, so no repository would pass — fill it in or remove it.";
  }
  return null;
}

/** The single reason a param is misconfigured, shown inline and repeated when a save is refused. */
export function paramProblem(param: FilterParamDef, value: unknown): string | null {
  if (param.kind === "groups") return groupsProblem(value);
  if (param.warnWhenEmpty && isEmptyParam(value)) return param.warnWhenEmpty;
  if (isBelowMin(param, value)) return `Must be at least ${param.min}.`;
  return null;
}

/** Whether the filter is on but misconfigured — drives both the inline hints and the save block. */
export function filterNeedsAttention(def: FilterDef, state: FilterState | undefined): boolean {
  if (!state?.enabled || !def.params?.length) return false;
  const badParam = def.params.some((p) => paramProblem(p, state[p.key]) !== null);
  return badParam || (Boolean(def.warnWhenAllEmpty) && isFilterInert(def, state));
}

export function isFilterInert(def: FilterDef, state: FilterState): boolean {
  if (def.inertWhen) return def.inertWhen(state);
  return (def.params ?? []).every((p) => isEmptyParam(state[p.key]));
}

export function filterConfigError(f: ConfigForm): string | null {
  if (f.main.issue_system === "YOUTRACK" && !f.main.youtrack_url.trim()) {
    return "A YouTrack instance URL is required when the issue system is YouTrack.";
  }
  const offenders: string[] = [];
  for (const section of activeSections(f)) {
    const map = f[section];
    for (const def of filtersFor(SECTION_DEFS[section], f.main.vcs)) {
      const state = map[def.field];
      if (!state?.enabled || !def.params?.length) continue;
      for (const p of def.params) {
        // A below-floor number can only come from a preset stored before the floor existed.
        if (paramProblem(p, state[p.key])) offenders.push(`${def.label} — ${p.label}`);
      }
      if (def.warnWhenAllEmpty && isFilterInert(def, state)) offenders.push(def.label);
    }
  }
  if (offenders.length === 0) return null;
  return `These filters are on but not configured: ${offenders.join("; ")}. Fill each one in, or turn the filter off.`;
}

export type FilterSection = "repo_search" | "pr_search" | "commit_search";

const SECTION_DEFS: Record<FilterSection, FilterDef[]> = {
  repo_search: REPO_FILTERS,
  pr_search: PR_FILTERS,
  commit_search: COMMIT_FILTERS,
};

// The editor hides the other change section, so nothing about it is shown or checked.
function activeSections(f: ConfigForm): FilterSection[] {
  return ["repo_search", f.main.code_change_type === "PR" ? "pr_search" : "commit_search"];
}

interface EnabledFilter {
  section: FilterSection;
  def: FilterDef;
  state: FilterState;
}

function enabledFilters(f: ConfigForm): EnabledFilter[] {
  return activeSections(f).flatMap((section) =>
    filtersFor(SECTION_DEFS[section], f.main.vcs)
      .filter((def) => f[section][def.field]?.enabled)
      .map((def) => ({ section, def, state: f[section][def.field] })),
  );
}

/** Applies a filter edit. A language edit moves the suggestions only once committed, see `withFilterCommit`. */
export function withFilterPatch(form: ConfigForm, section: FilterSection, field: string, patch: Partial<FilterState>): ConfigForm {
  const map: FilterMap = { ...form[section] };
  map[field] = { ...(map[field] ?? { enabled: false }), ...patch };
  return { ...form, [section]: map };
}

/** For a text field that was committed: picked from its list, confirmed with Enter or left. */
export function withFilterCommit(form: ConfigForm, section: FilterSection, field: string): ConfigForm {
  return section === "repo_search" && field === "language_filter" ? commitLanguage(form) : form;
}

/** Order-insensitive: reordering a suggested list is not editing it. */
export function holdsSuggestion(state: FilterState, suggestion: Record<string, string[]>): boolean {
  return Object.entries(suggestion).every(([key, values]) => {
    const current = strArr(state[key]);
    return current.length === values.length && values.every((v) => current.includes(v));
  });
}

/** Copies, so a form never shares a list with the language table. */
export function languageSuggestion(def: FilterDef, language: Language): Record<string, string[]> | null {
  const suggestion = def.suggest?.(language);
  return suggestion ? Object.fromEntries(Object.entries(suggestion).map(([key, values]) => [key, [...values]])) : null;
}

/** The suggestion a filter's values differ from, if its language has one. */
export function offeredSuggestion(def: FilterDef, state: FilterState, language: Language | undefined): Record<string, string[]> | null {
  const suggestion = language ? languageSuggestion(def, language) : null;
  return suggestion && !holdsSuggestion(state, suggestion) ? suggestion : null;
}

/** The language whose suggestion a filter holds, trying `preferred` first. */
function heldLanguage(def: FilterDef, state: FilterState, preferred?: Language): Language | undefined {
  const candidates = preferred ? [preferred, ...LANGUAGES] : LANGUAGES;
  return candidates.find((l) => {
    const suggestion = def.suggest?.(l);
    return suggestion != null && holdsSuggestion(state, suggestion);
  });
}

// Only the previous language's suggestion marks a value as untouched: one that happens to equal some
// other language's was chosen. Empty lists are no one's choice either, as on they match nothing or
// pass everything, so they are refilled too.
function isUntouched(def: FilterDef, state: FilterState, previous: Language | undefined): boolean {
  const lists = (def.params ?? []).filter((p) => p.kind === "tags");
  if (lists.every((p) => isEmptyParam(state[p.key]))) return true;
  const previousSuggestion = previous && def.suggest?.(previous);
  if (previousSuggestion) return holdsSuggestion(state, previousSuggestion);
  // The previous language had nothing for this filter, so it kept whatever came before it.
  return heldLanguage(def, state) !== undefined;
}

function applyLanguage(form: ConfigForm, language: Language, previous: Language | undefined): ConfigForm {
  const next = { ...form };
  for (const section of Object.keys(SECTION_DEFS) as FilterSection[]) {
    const map: FilterMap = { ...form[section] };
    for (const def of SECTION_DEFS[section]) {
      const state = map[def.field];
      const suggestion = languageSuggestion(def, language);
      if (state && suggestion && isUntouched(def, state, previous)) map[def.field] = { ...state, ...suggestion };
    }
    next[section] = map;
  }
  return next;
}

function languageText(form: ConfigForm): string {
  return str(form.repo_search.language_filter?.language);
}

function commitLanguage(form: ConfigForm): ConfigForm {
  const state = form.languageSuggestions;
  const text = languageText(form);
  if (text === state.committed) return form;
  const language = findLanguage(text);
  const committed = { ...form, languageSuggestions: { ...state, committed: text, applied: language?.name ?? state.applied } };
  if (!language || language.name === state.applied) return committed;
  return applyLanguage(committed, language, findLanguage(state.applied ?? ""));
}

// While the language is being typed it is not a language yet, and nothing is suggested for it.
function committedLanguageText(form: ConfigForm): string | undefined {
  const text = languageText(form);
  const on = Boolean(form.repo_search.language_filter?.enabled);
  return on && text === form.languageSuggestions.committed ? text : undefined;
}

/** The repository language the suggestions are for, once committed, while the language filter is on and names a known one. */
export function formLanguage(form: ConfigForm): Language | undefined {
  const text = committedLanguageText(form);
  return text === undefined ? undefined : findLanguage(text);
}

/** Moves every enabled filter that differs from the committed language's suggestion onto it. */
export function withLanguageSuggestions(form: ConfigForm): ConfigForm {
  const language = formLanguage(form);
  return enabledFilters(form).reduce((next, { section, def, state }) => {
    const offered = offeredSuggestion(def, state, language);
    return offered ? withFilterPatch(next, section, def.field, offered) : next;
  }, form);
}

/** Filters, by label, grouped under the language they were set for; `from` is null when that is unknown. */
export interface FiltersFrom {
  from: string | null;
  filters: string[];
}

/** What the language field says about the language-dependent filters, once a language is committed. */
export interface LanguageReview {
  language: string;
  /** On the language's suggestions in every other filter, but not in these. */
  differing: string[];
  /** The language has no suggestion for these, so they still hold another language's. */
  unsuggested: FiltersFrom[];
  /** Patterns no language suggests, written while the language was another one. */
  patterns: FiltersFrom | null;
}

export function languageReview(form: ConfigForm): LanguageReview | null {
  const text = committedLanguageText(form)?.trim();
  if (!text) return null;
  const language = findLanguage(text);
  const suggested = enabledFilters(form).filter(({ def }) => def.suggest);
  const review: LanguageReview = {
    language: language?.name ?? text,
    differing: suggested.filter(({ def, state }) => offeredSuggestion(def, state, language)).map(({ def }) => def.label),
    unsuggested: unsuggestedFilters(form, suggested, language),
    patterns: patternsToReview(form, text),
  };
  return review.differing.length || review.unsuggested.length || review.patterns ? review : null;
}

function unsuggestedFilters(form: ConfigForm, suggested: EnabledFilter[], language: Language | undefined): FiltersFrom[] {
  const applied = findLanguage(form.languageSuggestions.applied ?? "");
  const groups = new Map<string, string[]>();
  for (const { def, state } of suggested) {
    if (language && def.suggest!(language)) continue;
    const held = heldLanguage(def, state, applied);
    if (held) groups.set(held.name, [...(groups.get(held.name) ?? []), def.label]);
  }
  return [...groups].map(([from, filters]) => ({ from, filters }));
}

function patternsToReview(form: ConfigForm, language: string): FiltersFrom | null {
  const initial = form.languageSuggestions.initial.trim();
  if (initial.toLowerCase() === language.toLowerCase()) return null;
  const filters = enabledFilters(form)
    .filter(({ def, state }) => def.reviewOnLanguageChange?.some((key) => !isEmptyParam(state[key])))
    .map(({ def }) => def.label);
  return filters.length ? { from: findLanguage(initial)?.name ?? (initial || null), filters } : null;
}

export function supportsVcs(def: FilterDef, vcs: Vcs): boolean {
  return !def.vcs || def.vcs.includes(vcs);
}

export function filtersFor(defs: FilterDef[], vcs: Vcs): FilterDef[] {
  return defs.filter((d) => supportsVcs(d, vcs));
}

export function enabledCount(defs: FilterDef[], map: FilterMap): number {
  return defs.filter((d) => map[d.field]?.enabled).length;
}

// One-line summary for the presets list.
export function presetSummary(preset: Preset): string {
  const main = asRecord(preset.main);
  return str(main.code_change_type) === "COMMIT" ? "Commits" : "PRs";
}

export interface ConfigRow {
  k: string;
  v: string;
  muted?: boolean;
}
export interface ConfigGroup {
  title: string;
  rows: ConfigRow[];
}

function filterRows(defs: FilterDef[], map: FilterMap): ConfigRow[] {
  return defs.map((d) => {
    const st = map[d.field];
    if (!st?.enabled) return { k: d.label, v: "Off", muted: true };
    const params = d.params ?? [];
    const parts = params
      .map((p) => {
        const val = st[p.key];
        const shown =
          p.kind === "groups"
            ? groupArr(val).map((g) => `(${g.join(" | ")})`).join(" + ")
            : p.kind === "tags"
              ? strArr(val).join(", ")
              : str(val);
        // Several params on one filter are ambiguous without their labels
        // ("100 · 5000" vs "min stars 100 · max stars 5000").
        return shown && params.length > 1 ? `${p.label.toLowerCase()} ${shown}` : shown;
      })
      .filter(Boolean);
    return { k: d.label, v: parts.length ? `On · ${parts.join(" · ")}` : "On" };
  });
}

export function isVolumeMount(m: MountRow): boolean {
  return m.type?.toLowerCase() === "volume";
}

/** Docker settings the editor cannot change: only the ones a preset turns on, so a regular preset shows none. */
export function fileOnlyDockerRows(f: ConfigForm): ConfigRow[] {
  const d = f.docker;
  const volumes = d.mounts.filter(isVolumeMount).map((m) => m.machine_path);
  const rows: (ConfigRow | false)[] = [
    d.repository_in_image && { k: "Repository", v: "In the image: checked out, not cloned" },
    d.skip_container_validation && { k: "Dockerfile validation", v: "Skipped: the Dockerfile is stored unvalidated" },
    !!d.bazel_testlogs && { k: "Bazel test logs", v: `${d.bazel_testlogs} · results per test method` },
    d.env_passthrough.length > 0 && { k: "Passed-through env", v: d.env_passthrough.join(", ") },
    d.git_credentials.length > 0 && {
      k: "Git credentials",
      v: d.git_credentials.map((c) => `${c.host} from ${c.username_env} / ${c.password_env}`).join(", "),
    },
    volumes.length > 0 && { k: "Volume mounts", v: volumes.join(", ") },
  ];
  return rows.filter((r): r is ConfigRow => r !== false);
}

export function agentProfileRow(_f: ConfigForm): ConfigRow {
  return { k: "Validation worker profile", v: "Standard", muted: true };
}

// Human-readable grouping of a run's resolved config, for the run-detail page.
// `kind` decides whether to show the search or validation halves.
export function describeConfig(preset: Preset | RunConfig, kind: "SEARCH" | "VALIDATION" | "UNKNOWN"): ConfigGroup[] {
  const f = buildForm(preset);
  const groups: ConfigGroup[] = [];
  const dash = (s: string) => s || "—";

  if (kind !== "VALIDATION") {
    groups.push({
      title: "Main",
      rows: [
        { k: "Code change type", v: f.main.code_change_type === "PR" ? "Pull requests" : "Commits" },
        { k: CUTOFF_LABEL, v: f.main.code_change_cutoff_months === 0 ? "0 months — matched nothing" : `${f.main.code_change_cutoff_months} months` },
        {
          k: "VCS · issue system",
          v: `${f.main.vcs} · ${f.main.issue_system}${f.main.issue_system === "YOUTRACK" ? ` (${f.main.youtrack_url || "instance URL not set"})` : f.main.issue_system === "JIRA" ? ` (${f.main.jira_url})` : ""}`,
        },
        { k: "Fetch project version", v: f.fetch_version ? "On" : "Off", muted: !f.fetch_version },
      ],
    });
    groups.push({ title: "Repository filters", rows: filterRows(REPO_FILTERS, f.repo_search) });
    const isPr = f.main.code_change_type === "PR";
    groups.push({
      title: isPr ? "Pull request filters" : "Commit filters",
      rows: filterRows(isPr ? PR_FILTERS : COMMIT_FILTERS, isPr ? f.pr_search : f.commit_search),
    });
  }

  if (kind !== "SEARCH") {
    groups.push({
      title: "Validation",
      rows: [
        { k: "Validation strategy", v: f.validation.validation_strategy },
        { k: "Clone method", v: f.validation.clone_method },
        { k: "Docker repair attempts", v: String(f.validation.max_docker_repair_attempts) },
        {
          k: "Image saving",
          v: f.validation.push_images
            ? `PUSH · ${f.validation.image_registry} · ${f.validation.image_tag}`
            : "None",
          muted: !f.validation.push_images,
        },
        agentProfileRow(f),
      ],
    });
    groups.push({
      title: "Docker environment",
      rows: [
        { k: "Dockerfile directory", v: f.docker.dockerfile_directory },
        { k: "Image tag", v: f.docker.docker_image_tag },
        { k: "Build platform", v: dash(f.docker.build_platform || "Auto") },
        { k: "Docker in Docker", v: f.docker.is_docker_in_docker ? "On" : "Off", muted: !f.docker.is_docker_in_docker },
        { k: "Mounts", v: `${f.docker.mounts.length} cache mounts` },
        { k: "Post-clone script", v: dash(f.docker.post_clone_script), muted: !f.docker.post_clone_script },
        ...fileOnlyDockerRows(f),
      ],
    });
  }

  return groups;
}
