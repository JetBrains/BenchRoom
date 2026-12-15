import { useEffect, useMemo, useState, type ReactNode } from "react";
import { api, ApiError, TOKEN_CHECK_FAILED } from "../api/client";
import {
  DEFAULT_PRESET_NAME,
  runKind,
  type BuiltInPreset,
  type Collection,
  type MeResponse,
  type PipelineRun,
  type Preset,
} from "../api/types";
import { useApp, type LauncherInit } from "../app/context";
import { Combobox, SearchSelect, TokenInput } from "./ui/Combobox";
import { Field, NumberField, Segmented, Slider, Toggle } from "./ui/Controls";
import { PlayIcon, WarnIcon } from "./ui/Icons";
import { FilterList, LanguageReviewNote } from "./ui/FilterList";
import { ImageSavingFields } from "./ImageSavingFields";
import { Dropdown } from "./ui/Dropdown";
import { TaskPicker } from "./TaskPicker";
import { Modal } from "./ui/Modal";
import { RUNS_CACHE_KEY, refreshCached } from "../lib/cache";
import {
  CLONE_METHODS,
  COMMIT_FILTERS,
  ISSUE_SYSTEMS,
  PR_FILTERS,
  REPO_FILTERS,
  VALIDATION_STRATEGIES,
  VCS_IDS,
  buildForm,
  buildPayload,
  CUTOFF_LABEL,
  filterConfigError,
  enabledCount,
  filtersFor,
  formLanguage,
  languageReview,
  searchRunConfig,
  validationRunConfig,
  type ConfigForm,
  withFilterCommit,
  withFilterPatch,
  withLanguageSuggestions,
  type FilterState,
} from "../lib/config";
import { blockingCredentials, credentialBlockerMessage } from "../lib/credentials";
import { FEATURES } from "../lib/features";
import { LIMITS } from "../lib/limits";
import {
  MAX_TASKS_PER_RUN,
  TC_BUILD_LIMIT_MINUTES,
  formatEstimate,
  maxTasksPerRun,
  resolveValidationSplit,
  STANDARD_LIMITS,
  type BatchLimits,
  type BuildBounds,
} from "../lib/validationBatching";
import {
  launchFromRun,
  patchLaunch,
  searchCollectionTarget,
  seededTaskCount,
  startingPreset,
  type Launch,
  type LaunchDraft,
  type Mode,
  type RunType,
} from "../lib/launch";
import { navigate } from "../lib/router";
import { DEFAULT_RUN_DEFAULTS, getRunDefaults, tokensForRequest, useTokens } from "../lib/settings";
import { formatNumber, shortId } from "../util/format";

// "both" starts the search only — chaining validation onto it needs backend
// support, so it ships behind FEATURES.searchThenValidation.

const RUN_TYPES: { value: RunType; label: string }[] = [
  { value: "search", label: "Search" },
  { value: "validation", label: "Validation" },
  ...(FEATURES.searchThenValidation ? [{ value: "both" as RunType, label: "Search + validation" }] : []),
];

type TaskChoice = "pending" | "chosen";

const TASK_CHOICES: { value: TaskChoice; label: string }[] = [
  { value: "pending", label: "First pending" },
  { value: "chosen", label: "Chosen tasks" },
];

function AddList({ values, placeholder, onChange }: { values: string[]; placeholder: string; onChange: (v: string[]) => void }) {
  return <TokenInput values={values} options={[]} placeholder={placeholder} width={300} onChange={onChange} />;
}

// The target a built-in preset filled in is its own: another preset loaded over it takes it out, unless it was edited.
function withoutBuiltInTarget(l: Launch): Partial<Launch> {
  const untouched = l.builtInTarget !== undefined && l.specificRepos.join("\n") === l.builtInTarget.join("\n");
  return untouched ? { repoMode: "filters", specificRepos: [], builtInTarget: undefined } : { builtInTarget: undefined };
}

interface BuildSplit {
  tasks: number;
  builds: number;
  batch: number;
  minutes: number;
  bounds: BuildBounds;
  limits: BatchLimits;
}

/** From this many parallel builds on, the launcher points out that the agents are shared. */
const SHARED_AGENT_WARNING_BUILDS = 5;

/**
 * A build count means little on its own; the batch size and the time it implies are
 * the tradeoff the slider is moving. The estimate is also the whole reason the track
 * has a floor, so a split that leans on it says so — the estimate is an average, and
 * one slow task is what turns a long build into a killed one.
 */
function buildSplitHint({ tasks, builds, batch, minutes, bounds, limits }: BuildSplit): ReactNode {
  const split = `${builds} build${builds === 1 ? "" : "s"} × up to ${batch} task${batch === 1 ? "" : "s"} · ${formatEstimate(minutes)} per build`;
  const forced = bounds.min === bounds.max ? ` · the only split ${formatNumber(tasks)} tasks allow` : "";
  const sharedAgents = builds >= SHARED_AGENT_WARNING_BUILDS && (
    <>
      <br />
      <span className="warn">
        Queues {builds} TeamCity builds at once on agents shared with other teams. You can pause the run from its page.
      </span>
    </>
  );
  if (minutes < limits.warnAtBuildMinutes) {
    return sharedAgents ? <>{split}{forced}{sharedAgents}</> : `${split}${forced}`;
  }
  const remedy = builds < bounds.max ? "add builds to shrink the batches" : "validate fewer tasks to shrink the batches";
  return (
    <>
      {split}
      {forced}
      <br />
      <span className="warn">
        A task slower than the ~{limits.minutesPerTask} min average could hit TeamCity's {TC_BUILD_LIMIT_MINUTES / 60}h build limit — {remedy}.
      </span>
      {sharedAgents}
    </>
  );
}

export function NewRunDialog({
  init,
  draft,
  onClose,
}: {
  init: LauncherInit;
  /** Restores a form parked while the user was in Settings. */
  draft?: LaunchDraft;
  onClose: () => void;
}) {
  const { toast, suspendLaunch } = useApp();
  const tokens = useTokens();
  const [presets, setPresets] = useState<Preset[] | null>(null);
  const [builtIns, setBuiltIns] = useState<BuiltInPreset[] | null>(null);
  const [recentRuns, setRecentRuns] = useState<PipelineRun[]>([]);
  const [collections, setCollections] = useState<Collection[]>([]);
  // Tells the caller's own datasets from shared ones; null when unknown, which then only costs the badges.
  const [me, setMe] = useState<MeResponse | null>(null);
  const [form, setForm] = useState<ConfigForm | null>(draft?.form ?? null);
  const [launch, setLaunch] = useState<Launch | null>(draft?.launch ?? null);
  const [advRepo, setAdvRepo] = useState(false);
  const [advChange, setAdvChange] = useState(false);
  const [advSearch, setAdvSearch] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);
  const [pickingTasks, setPickingTasks] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // Set when there was nothing to seed the form from: no preset or run config, and no default preset either.
  const [seedFailed, setSeedFailed] = useState(false);
  // The orchestrator tried the LLM token before launching anything and the server refused it.
  // Unlike a missing token this can't be known up front, so it's kept apart from `error` to
  // point the user at Settings rather than at the form.
  const [tokenCheckFailed, setTokenCheckFailed] = useState<string | null>(null);
  // Pending tasks in the dataset being validated. `null` while unknown — either not
  // fetched yet or the fetch failed — and the fields then fall back to the absolute
  // limits, which the orchestrator enforces regardless of what the UI believed.
  const [pendingTasks, setPendingTasks] = useState<number | null>(null);

  // Load presets, datasets and recent runs once; then seed the form from the
  // requested source. On failure we fall back to an empty list so the dialog still
  // opens (seeded from the default preset) rather than hanging on "Loading settings…".
  useEffect(() => {
    let alive = true;
    void api
      .listPresets()
      .then((list) => alive && setPresets(list))
      .catch(() => alive && setPresets([]));
    void api
      .listBuiltInPresets()
      .then((list) => alive && setBuiltIns(list))
      .catch(() => alive && setBuiltIns([]));
    void api
      .listCollections()
      .then((list) => alive && setCollections(list))
      .catch(() => alive && setCollections([]));
    void api
      .listRuns(20)
      .then((r) => alive && setRecentRuns(r))
      .catch(() => alive && setRecentRuns([]));
    void api
      .getMe()
      .then((m) => alive && setMe(m))
      .catch(() => alive && setMe(null));
    return () => {
      alive = false;
    };
  }, []);

  // Null when the built-in presets failed to load.
  const defaultPreset = builtIns?.find((p) => p.name === DEFAULT_PRESET_NAME) ?? null;

  useEffect(() => {
    if (!presets || !builtIns || form) return;
    void seed(init);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [presets, builtIns]);

  async function seed(source: LauncherInit) {
    if (!presets) return;
    if (source.fromRun) {
      const loaded = await formOfRun(source.fromRun);
      if (!loaded) {
        setSeedFailed(true);
        return;
      }
      setForm(loaded.form);
      setLaunch({ ...launchFromRun(source.fromRun), presetId: "", presetName: loaded.name, advVal: false, edited: false });
      return;
    }
    const preset = source.presetId ? presets.find((p) => p.id === source.presetId) : startingPreset(presets);
    const settings = preset ?? defaultPreset;
    if (!settings) {
      setSeedFailed(true);
      return;
    }
    const rd = preset ? getRunDefaults(preset.id) : undefined;
    setForm(buildForm(settings));
    setLaunch({
      type: source.type ?? "search",
      presetId: preset?.id ?? "",
      presetName: settings.name,
      collectionTag: source.collectionTag ?? "",
      collectionId: null,
      repoMode: source.specificRepos?.length ? "specific" : "filters",
      changeMode: source.specificPrNumbers?.length ? "specific" : "filters",
      specificRepos: source.specificRepos ?? [],
      specificPrNumbers: (source.specificPrNumbers ?? []).map(String),
      specificCommits: [],
      maxTasksToFind: rd?.maxTasksToFind ?? DEFAULT_RUN_DEFAULTS.maxTasksToFind,
      maxTasksToValidate: seededTaskCount((rd ?? DEFAULT_RUN_DEFAULTS).maxTasksToValidate),
      maxParallelTeamCityBuilds: null,
      chosenTaskIds: null,
      reuseExistingTasks: true,
      advVal: false,
      edited: false,
    });
  }

  // The run's parameters are on the run itself, but the config it ran with is a
  // separate fetch. When that fetch fails the parameters are still worth keeping,
  // so the form falls back to the default preset rather than the whole re-run failing.
  // Null when that is missing too.
  async function formOfRun(run: PipelineRun): Promise<{ form: ConfigForm; name: string } | null> {
    try {
      const cfg = await api.getRunConfig(run.id);
      return { form: buildForm(cfg), name: cfg.name };
    } catch {
      if (!defaultPreset) {
        toast("Couldn't load that run's config", "error");
        return null;
      }
      toast("Couldn't load that run's config — using the default settings", "warn");
      return { form: buildForm(defaultPreset), name: run.parameters?.presetName ?? "" };
    }
  }

  async function loadPreset(preset: Preset) {
    const rd = getRunDefaults(preset.id);
    setForm(buildForm(preset));
    setMenuOpen(false);
    setLaunch((l) =>
      l
        ? {
            ...l,
            ...withoutBuiltInTarget(l),
            presetId: preset.id,
            presetName: preset.name,
            fromRunId: undefined,
            edited: false,
            maxTasksToFind: rd.maxTasksToFind,
            maxTasksToValidate: seededTaskCount(rd.maxTasksToValidate),
            maxParallelTeamCityBuilds: null,
          }
        : l,
    );
  }

  // A built-in preset is not stored, so no run defaults were saved for it and the run is labelled with its name.
  // Unlike a preset it names a search target, a repository identifier.
  function loadBuiltIn(builtIn: BuiltInPreset) {
    const target = builtIn.specificRepoIdentifiers;
    setForm(buildForm(builtIn));
    setMenuOpen(false);
    setLaunch((l) =>
      l
        ? {
            ...l,
            ...withoutBuiltInTarget(l),
            ...(target.length > 0 ? { repoMode: "specific" as const, specificRepos: target, builtInTarget: target } : {}),
            presetId: "",
            presetName: builtIn.name,
            fromRunId: undefined,
            edited: false,
            maxTasksToFind: DEFAULT_RUN_DEFAULTS.maxTasksToFind,
            maxTasksToValidate: seededTaskCount(DEFAULT_RUN_DEFAULTS.maxTasksToValidate),
            maxParallelTeamCityBuilds: null,
          }
        : l,
    );
  }

  async function loadFromRun(run: PipelineRun) {
    setMenuOpen(false);
    const loaded = await formOfRun(run);
    if (!loaded) return;
    setForm(loaded.form);
    setLaunch((l) => (l ? { ...l, ...launchFromRun(run), builtInTarget: undefined, presetId: "", presetName: loaded.name, edited: false } : l));
  }

  const patchL = (patch: Partial<Launch>) => setLaunch((l) => (l ? { ...patchLaunch(l, patch), edited: true } : l));
  const patchMain = (patch: Partial<ConfigForm["main"]>) => {
    setForm((f) => (f ? { ...f, main: { ...f.main, ...patch } } : f));
    setLaunch((l) => (l ? { ...l, edited: true } : l));
  };
  const patchVal = (patch: Partial<ConfigForm["validation"]>) => {
    setForm((f) => (f ? { ...f, validation: { ...f.validation, ...patch } } : f));
    setLaunch((l) => (l ? { ...l, edited: true } : l));
  };
  const patchFilter = (section: "repo_search" | "pr_search" | "commit_search", field: string, patch: Partial<FilterState>) => {
    setForm((f) => (f ? withFilterPatch(f, section, field, patch) : f));
    setLaunch((l) => (l ? { ...l, edited: true } : l));
  };
  const commitFilter = (section: "repo_search" | "pr_search" | "commit_search", field: string) =>
    setForm((f) => (f ? withFilterCommit(f, section, field) : f));
  const useLanguageSuggestions = () => {
    setForm((f) => (f ? withLanguageSuggestions(f) : f));
    setLaunch((l) => (l ? { ...l, edited: true } : l));
  };

  const wantSearch = launch?.type === "search" || launch?.type === "both";
  // For "both" the validation half runs later (no auto-chain), so its settings
  // would be discarded now — only show/edit them for a pure validation run.
  const wantVal = launch?.type === "validation";
  const isPr = form?.main.code_change_type === "PR";
  const changeSection = isPr ? "pr_search" : "commit_search";
  // Named repositories skip the language filter, so it says nothing about them.
  const language = form && launch?.repoMode === "filters" ? formLanguage(form) : undefined;

  // Several datasets can share a name across owners, so rows are keyed by id and other owners'
  // carry their email.
  const datasetChoices = useMemo(
    () =>
      collections.map((c) => ({
        id: c.id,
        label: c.tag,
        badge: me && c.ownerEmail === me.email ? undefined : c.ownerEmail,
      })),
    [collections, me],
  );
  const validatedCollection = useMemo(
    () => collections.find((c) => c.id === launch?.collectionId),
    [collections, launch?.collectionId],
  );
  // The field shows only the chosen dataset's name; whose it is would otherwise be visible only
  // in the open list.
  const chosenDatasetOwner = datasetChoices.find((c) => c.id === launch?.collectionId)?.badge;
  const chosenDatasetOwnerBadge = chosenDatasetOwner && (
    <span className="owner-label ellipsis" style={{ maxWidth: 240 }} title={`Created by ${chosenDatasetOwner}`}>
      {chosenDatasetOwner}
    </span>
  );

  // Only pending tasks are validated, so their count is the run's real ceiling —
  // a lower one than the absolute limit for all but the largest datasets — and their
  // repositories are what the run's settings have to fit.
  useEffect(() => {
    setPendingTasks(null);
    if (!wantVal || !validatedCollection) return;
    let alive = true;
    void api
      .getCollectionTaskStats(validatedCollection.id)
      .then((stats) => alive && setPendingTasks(stats.pending))
      .catch(() => {});
    return () => {
      alive = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [wantVal, validatedCollection?.id]);

  // Only a validation run started on its own takes chosen tasks: one after a search has no tasks to choose from yet.
  const chosenTasks = launch?.type === "validation" ? launch.chosenTaskIds : null;
  const validation = useMemo(
    () =>
      resolveValidationSplit({
        availablePending: chosenTasks ? chosenTasks.length : pendingTasks,
        tasks: chosenTasks?.length ?? launch?.maxTasksToValidate ?? MAX_TASKS_PER_RUN,
        builds: launch?.maxParallelTeamCityBuilds ?? null,
        limits: STANDARD_LIMITS,
      }),
    [chosenTasks, launch?.maxTasksToValidate, launch?.maxParallelTeamCityBuilds, pendingTasks],
  );
  const maxChosenTasks = maxTasksPerRun(validation.limits);

  // With no task to split, the slider would show the split of one task that isn't there.
  const noTasksToSplit = !validatedCollection || (chosenTasks ? chosenTasks.length : pendingTasks) === 0;

  // A build count that suited the old task count may not even be allowed for the new
  // one, so choosing tasks re-picks it — the point of the recommendation.
  const setTasksToValidate = (tasks: number) =>
    patchL({
      maxTasksToValidate: tasks,
      maxParallelTeamCityBuilds: null,
    });

  const summary = useMemo(() => {
    if (!form || !launch) return "";
    if (launch.type === "validation") {
      return `Validation · ${formatNumber(validation.tasks)} tasks · ${validation.builds} parallel TC builds`;
    }
    const scope = launch.repoMode === "specific" ? `${launch.specificRepos.length} repositories` : `${enabledCount(filtersFor(REPO_FILTERS, form.main.vcs), form.repo_search)} repo filters`;
    return `${launch.type === "both" ? "Search + validation" : "Search"} · ${isPr ? "pull requests" : "commits"} · ${scope} · max ${formatNumber(launch.maxTasksToFind)}`;
  }, [form, launch, isPr, validation]);

  // "Specific" with an empty list goes out as an empty list, which the backend reads
  // as "no constraint given" — the run then searches everything, which is the one
  // thing choosing "specific" meant not to do.
  const emptySpecificList = useMemo(() => {
    if (!launch || !wantSearch) return null;
    if (launch.repoMode === "specific" && launch.specificRepos.length === 0) {
      return "Add at least one repository, or switch back to search by filters.";
    }
    if (launch.changeMode === "specific") {
      // A PR number that doesn't parse is dropped on the way out, so a list of
      // nothing but those arrives just as empty.
      const changes = isPr
        ? launch.specificPrNumbers.filter((n) => Number.isFinite(Number(n)))
        : launch.specificCommits;
      if (changes.length === 0) {
        return isPr
          ? "Add at least one pull request number, or switch back to search by filters."
          : "Add at least one commit hash, or switch back to search by filters.";
      }
    }
    return null;
  }, [launch, wantSearch, isPr]);

  // A validation run has nowhere to look without one: it names its dataset by id, so
  // only a dataset picked from the list will do.
  const missingDataset =
    launch && wantVal && !validatedCollection ? "Choose the dataset to validate." : null;
  // A search may write to a dataset that doesn't exist yet, but not to no dataset:
  // an unnamed one can only ever be found again by its id.
  const missingDatasetName =
    launch && wantSearch && !launch.collectionTag.trim() ? "Name the dataset this run writes to." : null;
  // Validation of nothing is a run that fails on the orchestrator's own check, so it
  // is worth catching here while the dataset can still be swapped for another.
  const noPendingTasks =
    wantVal && pendingTasks === 0 ? "That dataset has no pending tasks left to validate." : null;
  const noChosenTasks = chosenTasks?.length === 0 ? "Choose the tasks to validate." : null;
  // Loading other settings after the choice can lower the cap below it.
  const tooManyChosenTasks =
    chosenTasks && chosenTasks.length > maxChosenTasks
      ? `${formatNumber(chosenTasks.length)} tasks are chosen, but a run with these settings validates at most ${formatNumber(maxChosenTasks)}. Choose fewer.`
      : null;
  const emptyFilters = form ? filterConfigError(form) : null;
  const blocker =
    missingDataset ?? missingDatasetName ?? noPendingTasks ?? noChosenTasks ?? tooManyChosenTasks ?? emptySpecificList ?? emptyFilters;
  // No token, no run.
  const missingCredentials = form && launch ? blockingCredentials(tokens, form.main, launch.type) : [];
  const credentialBlocker = form ? credentialBlockerMessage(missingCredentials) : null;

  async function start() {
    if (!form || !launch) return;
    setSubmitting(true);
    setError(null);
    setTokenCheckFailed(null);
    const envParameters = tokensForRequest();
    const presetName = launch.presetName;
    try {
      let firstRunId = "";
      // A run can start with only some of its TeamCity builds launched; the backend reports that in
      // `message` on an otherwise successful response, so it has to reach the user.
      let warning: string | null = null;
      if (launch.type === "search" || launch.type === "both") {
        const res = await api.startSearch({
          // The name is non-empty by the time Start is clickable: `blocker` gates on it.
          collectionTarget: searchCollectionTarget(launch, collections, me?.email ?? null),
          presetName,
          config: searchRunConfig(form),
          maxTasksToFind: launch.maxTasksToFind,
          specificRepoIdentifiers: launch.repoMode === "specific" ? launch.specificRepos : [],
          specificPrNumbers:
            launch.changeMode === "specific" && isPr
              ? launch.specificPrNumbers.map((n) => Number(n)).filter((n) => Number.isFinite(n))
              : [],
          specificCommitHashes: launch.changeMode === "specific" && !isPr ? launch.specificCommits : [],
          envParameters,
        });
        firstRunId = res.pipelineRunId;
        warning = res.message ?? null;
      }
      if (launch.type === "validation" && validatedCollection) {
        const res = await api.startValidation({
          collectionId: validatedCollection.id,
          presetName,
          config: validationRunConfig(form),
          tasks: chosenTasks ? { type: "chosen", taskInstanceIds: chosenTasks } : { type: "first_pending", count: validation.tasks },
          maxParallelTeamCityBuilds: validation.builds,
          envParameters,
          reuseExistingTasks: launch.reuseExistingTasks,
        });
        firstRunId = res.pipelineRunId;
        warning = res.message ?? null;
      }
      onClose();
      const started =
        launch.type === "both"
          ? "Search started — start validation from the dataset once it finishes."
          : `${launch.type === "validation" ? "Validation" : "Search"} run started`;
      // Starting a run leaves the user where they were: the run keeps going whether
      // or not anyone watches it, and being thrown onto a run page mid-task loses
      // the page they were reading. The toast carries the way in instead.
      toast(warning ? `${started} — ${warning}` : started, warning ? "warn" : "success", {
        label: firstRunId ? `Open run ${shortId(firstRunId)}` : "Open runs",
        onClick: () => navigate(firstRunId ? { name: "run", id: firstRunId } : { name: "runs" }),
      });
      // The runs list polls on a 10s beat; without this the run the user just
      // started is missing from a list they are looking at.
      refreshCached(RUNS_CACHE_KEY);
    } catch (e) {
      if (e instanceof ApiError && e.code === TOKEN_CHECK_FAILED) {
        setTokenCheckFailed(e.message);
        toast(`Run not started — ${e.message}`, "warn");
      } else {
        setError(e instanceof Error ? e.message : "Could not start run");
      }
      // Other runs took the chosen tasks first, so they are chosen again from what is left.
      if (chosenTasks && e instanceof ApiError && e.status === 409) patchL({ chosenTaskIds: [] });
      // A start that fails can still have created the dataset it named: the orchestrator keeps it
      // for a retry. Without it in the list, the retry would ask to create it again and get a 409.
      void api.listCollections().then(setCollections).catch(() => {});
    } finally {
      setSubmitting(false);
    }
  }

  async function saveAsPreset() {
    if (!form) return;
    if (emptyFilters) {
      toast(emptyFilters, "error");
      return;
    }
    const name = `${launch?.presetName ?? "custom"}-${Math.random().toString(36).slice(2, 5)}`;
    setMenuOpen(false);
    try {
      const saved = await api.createPreset(buildPayload({ ...form, name }));
      toast(`Preset "${saved.name}" created from these settings — rename it in Presets`);
    } catch (e) {
      toast(e instanceof Error ? e.message : "Could not save preset", "error");
    }
  }

  // Settings can now come from nothing saved — no preset is preselected by name — so every label
  // below has to cope with an empty source name.
  const sourceName = launch?.fromRunId ? `run ${shortId(launch.fromRunId, 10)}` : launch?.presetName;
  const preloadNote = !launch
    ? ""
    : launch.edited
      ? "Edited for this run — the settings it came from are unchanged"
      : sourceName
        ? `Settings from ${sourceName}${launch.fromRunId && launch.presetName ? ` · config ${launch.presetName}` : ""}`
        : "";

  const header = (
    <Dropdown
      label={
        <span className="ellipsis" style={{ maxWidth: 180 }}>
          {launch?.edited ? "Custom settings" : sourceName || "Preset"}
        </span>
      }
      title={sourceName}
      open={menuOpen && presets !== null}
      onOpenChange={setMenuOpen}
    >
      {builtIns && builtIns.length > 0 && (
        <>
          <div className="menu-label">Load settings from built-in presets</div>
          {builtIns.map((s) => (
            <button key={s.name} className="menu-item" onClick={() => loadBuiltIn(s)} title={s.description}>
              {s.name}
              <span className="note ellipsis trimmed">{s.description}</span>
            </button>
          ))}
          <div className="menu-sep" />
        </>
      )}
      <div className="menu-label">Load settings from preset</div>
      {presets?.map((p) => (
        <button key={p.id} className="menu-item" onClick={() => loadPreset(p)} title={p.name}>
          <span className="ellipsis">{p.name}</span>
          {!(me && p.ownerEmail === me.email) && (
            <span className="owner-label ellipsis" title={`Created by ${p.ownerEmail}`}>
              {p.ownerEmail}
            </span>
          )}
        </button>
      ))}
      {recentRuns.length > 0 && (
        <>
          <div className="menu-sep" />
          <div className="menu-label">Copy settings from a run</div>
          {recentRuns.slice(0, 6).map((r) => (
            <button key={r.id} className="menu-item" onClick={() => loadFromRun(r)} title={r.collection.tag}>
              {shortId(r.id, 10)}
              <span className="note ellipsis">
                {runKind(r).toLowerCase()} · {r.collection.tag}
              </span>
              {!(me && r.collection.ownerEmail === me.email) && (
                <span className="owner-label ellipsis" title={`Dataset created by ${r.collection.ownerEmail}`}>
                  {r.collection.ownerEmail}
                </span>
              )}
            </button>
          ))}
        </>
      )}
      <div className="menu-sep" />
      <button className="menu-item" onClick={saveAsPreset}>
        Save these settings as a preset
      </button>
    </Dropdown>
  );

  const footer = (
    <>
      <span className="grow muted" style={{ fontSize: 12 }}>
        {error || blocker ? <span className="form-error">{error ?? blocker}</span> : summary}
      </span>
      <button className="btn" onClick={onClose}>
        Cancel
      </button>
      <button
        className="btn btn-primary"
        disabled={submitting || !form || !!blocker || !!credentialBlocker}
        onClick={start}
      >
        <PlayIcon />
        {submitting
          ? "Starting…"
          : launch?.type === "both"
            ? "Start search + validation"
            : launch?.type === "validation"
              ? "Start validation"
              : "Start search"}
      </button>
    </>
  );

  const tokenWarning = credentialBlocker ?? tokenCheckFailed;
  const notice = tokenWarning && form && launch && (
    <div className="banner banner-warn" style={{ margin: 0 }}>
      <WarnIcon />
      <div className="grow" style={{ fontWeight: 600 }}>
        {tokenWarning}
      </div>
      <button className="btn btn-sm" style={{ flex: "none" }} onClick={() => suspendLaunch({ form, launch })}>
        {credentialBlocker ? "Add tokens in Settings" : "Update tokens in Settings"}
      </button>
    </div>
  );

  return (
    <Modal title="New run" onClose={onClose} footer={footer} notice={notice} headerExtra={header}>
      {seedFailed ? (
        <div className="placeholder error">Couldn't load the default settings.</div>
      ) : !form || !launch ? (
        <div className="placeholder">Loading settings…</div>
      ) : (
        <>
          <div className="muted ellipsis" style={{ fontSize: 12, marginTop: -8 }} title={preloadNote}>
            {preloadNote}
          </div>


          <Field label="Run type" hint={launch.type === "both" ? "Search runs first; start validation from the dataset once it completes." : launch.type === "search" ? "Finds new task candidates and writes them to a dataset." : "Validates pending tasks of a dataset in Docker."}>
            <Segmented<RunType>
              size="lg"
              options={RUN_TYPES}
              value={launch.type}
              onChange={(v) => patchL({ type: v })}
            />
          </Field>

          {wantVal ? (
            <Field label="Dataset" hint="Validation works through the pending tasks of a dataset a search already filled.">
              <div className="row">
                <SearchSelect
                  value={launch.collectionId ?? ""}
                  choices={datasetChoices}
                  onChange={(id) =>
                    patchL({ collectionId: id, collectionTag: collections.find((c) => c.id === id)?.tag ?? "" })
                  }
                  placeholder={datasetChoices.length ? "Type to filter…" : "No datasets yet — run a search first"}
                  noMatch="No dataset matches"
                  width={420}
                  mono={false}
                />
                {chosenDatasetOwnerBadge}
              </div>
            </Field>
          ) : (
            <Field
              label="Dataset name"
              hint="A typed name adds to your own dataset of that name, or creates it if you have none. To add to someone else's dataset, pick it from the list."
            >
              <div className="row">
                <Combobox
                  value={launch.collectionTag}
                  choices={datasetChoices}
                  // Typing drops a picked dataset: a typed name only ever means the caller's own.
                  onChange={(v) => patchL({ collectionTag: v, collectionId: null })}
                  onPick={(c) => patchL({ collectionTag: c.label, collectionId: c.id })}
                  placeholder="Name this dataset"
                  width={320}
                  mono={false}
                />
                {chosenDatasetOwnerBadge}
              </div>
            </Field>
          )}


          {wantSearch && (
            <div className="col" style={{ gap: 14, borderTop: "1px solid var(--border)", paddingTop: 16 }}>
              <div className="row baseline" style={{ gap: 8 }}>
                <span className="badge badge-search">SEARCH</span>
                <span className="subsection-label">Search settings</span>
              </div>
              <div className="field-grid">
                <Sel label="VCS" value={form.main.vcs} options={VCS_IDS} onChange={(v) => patchMain({ vcs: v })} width={140} />
                <Sel label="Issue system" value={form.main.issue_system} options={ISSUE_SYSTEMS} onChange={(v) => patchMain({ issue_system: v })} width={160} />
                {form.main.issue_system === "JIRA" && (
                  <Field label="Jira URL" style={{ maxWidth: 280 }}>
                    <input className="input" value={form.main.jira_url} onChange={(e) => patchMain({ jira_url: e.target.value })} />
                  </Field>
                )}
                {form.main.issue_system === "YOUTRACK" && (
                  <Field label="YouTrack instance URL" required style={{ maxWidth: 320 }}>
                    <input className="input" value={form.main.youtrack_url} onChange={(e) => patchMain({ youtrack_url: e.target.value })} placeholder="https://youtrack.example" />
                  </Field>
                )}
                <Sel label="Code change type" value={form.main.code_change_type} options={["PR", "COMMIT"] as const} onChange={(v) => patchMain({ code_change_type: v })} />
                <NumberField label="Max tasks to find" value={launch.maxTasksToFind} onChange={(v) => patchL({ maxTasksToFind: v })} {...LIMITS.maxTasksToFind} />
                <NumberField label={`${CUTOFF_LABEL} (months)`} value={form.main.code_change_cutoff_months} onChange={(v) => patchMain({ code_change_cutoff_months: v })} {...LIMITS.codeChangeCutoffMonths} />
              </div>

              <span className="subsection-label">Repositories</span>
              <Segmented<Mode>
                options={[
                  { value: "filters", label: "Search by filters" },
                  { value: "specific", label: "Specific repositories" },
                ]}
                value={launch.repoMode}
                onChange={(v) => patchL({ repoMode: v })}
              />
              {launch.repoMode === "filters" ? (
                <FilterList
                  defs={REPO_FILTERS}
                  vcs={form.main.vcs}
                  language={language}
                  map={form.repo_search}
                  notes={{ language_filter: <LanguageReviewNote review={languageReview(form)} onUseSuggestions={useLanguageSuggestions} /> }}
                  onChange={(field, patch) => patchFilter("repo_search", field, patch)}
                  onCommit={(field) => commitFilter("repo_search", field)}
                  advancedOpen={advRepo}
                  onToggleAdvanced={() => setAdvRepo((a) => !a)}
                  note=""
                />
              ) : (
                <AddList values={launch.specificRepos} placeholder="owner/repo, then Enter" onChange={(v) => patchL({ specificRepos: v })} />
              )}

              <span className="subsection-label">{isPr ? "Pull requests" : "Commits"}</span>
              <Segmented<Mode>
                options={[
                  { value: "filters", label: "Search by filters" },
                  { value: "specific", label: isPr ? "Specific pull requests" : "Specific commits" },
                ]}
                value={launch.changeMode}
                onChange={(v) => patchL({ changeMode: v })}
              />
              {launch.changeMode === "filters" ? (
                <FilterList defs={isPr ? PR_FILTERS : COMMIT_FILTERS} vcs={form.main.vcs} language={language} map={form[changeSection]} onChange={(field, patch) => patchFilter(changeSection, field, patch)} advancedOpen={advChange} onToggleAdvanced={() => setAdvChange((a) => !a)} note="" />
              ) : isPr ? (
                <AddList values={launch.specificPrNumbers} placeholder="PR number, then Enter" onChange={(v) => patchL({ specificPrNumbers: v })} />
              ) : (
                <AddList values={launch.specificCommits} placeholder="commit hash, then Enter" onChange={(v) => patchL({ specificCommits: v })} />
              )}

              <button className="disclosure" onClick={() => setAdvSearch((a) => !a)}>
                <span className={advSearch ? "chev open" : "chev"}>▸</span>
                Advanced search settings
              </button>
              {advSearch && (
                <div className="subpanel">
                  <label
                    className="toggle-line"
                    onClick={() => {
                      setForm((f) => (f ? { ...f, fetch_version: !form.fetch_version } : f));
                      setLaunch((l) => (l ? { ...l, edited: true } : l));
                    }}
                  >
                    <Toggle
                      on={form.fetch_version}
                      onChange={() => {
                        setForm((f) => (f ? { ...f, fetch_version: !form.fetch_version } : f));
                        setLaunch((l) => (l ? { ...l, edited: true } : l));
                      }}
                    />
                    <span>Fetch project version for each task</span>
                  </label>
                  <span className="muted" style={{ fontSize: 12 }}>
                    Tasks the dataset already holds are skipped. To collect one again, remove it from the dataset first.
                  </span>
                </div>
              )}
            </div>
          )}

          {pickingTasks && validatedCollection && chosenTasks && (
            <TaskPicker
              collectionId={validatedCollection.id}
              datasetName={validatedCollection.tag}
              chosen={chosenTasks}
              maxTasks={maxChosenTasks}
              onCancel={() => setPickingTasks(false)}
              onDone={(ids) => {
                setPickingTasks(false);
                patchL({ chosenTaskIds: ids, maxParallelTeamCityBuilds: null });
              }}
            />
          )}

          {wantVal && (
            <div className="col" style={{ gap: 14, borderTop: "1px solid var(--border)", paddingTop: 16 }}>
              <div className="row baseline" style={{ gap: 8 }}>
                <span className="badge badge-validation">VALIDATION</span>
                <span className="subsection-label">Validation settings</span>
              </div>
              {launch.type === "validation" && (
                <Field label="Which tasks" hint="Choose the tasks yourself to validate some of the dataset with one preset and the rest with another.">
                  <Segmented<TaskChoice>
                    options={TASK_CHOICES}
                    value={launch.chosenTaskIds ? "chosen" : "pending"}
                    onChange={(v) => {
                      patchL({ chosenTaskIds: v === "chosen" ? (launch.chosenTaskIds ?? []) : null, maxParallelTeamCityBuilds: null });
                      if (v === "chosen" && validatedCollection) setPickingTasks(true);
                    }}
                  />
                </Field>
              )}
              <div className="field-grid">
                {chosenTasks ? (
                  <Field label="Tasks to validate" hint="Pending tasks that no other run holds">
                    <div className="row" style={{ gap: 8 }}>
                      <span>{formatNumber(chosenTasks.length)} chosen</span>
                      <button type="button" className="btn btn-sm" disabled={!validatedCollection} onClick={() => setPickingTasks(true)}>
                        Choose tasks…
                      </button>
                    </div>
                  </Field>
                ) : (
                  <NumberField
                    label="Tasks to validate"
                    value={validation.tasks}
                    onChange={setTasksToValidate}
                    min={1}
                    max={validation.cap}
                    hint={validation.available === null ? undefined : `${formatNumber(validation.available)} pending`}
                    width={270}
                    action={
                      <button
                        type="button"
                        className="btn btn-sm"
                        disabled={validation.tasks >= validation.cap}
                        title="The most this run may take on"
                        onClick={() => setTasksToValidate(validation.cap)}
                      >
                        Validate all
                      </button>
                    }
                  />
                )}
                <Sel label="Strategy" value={form.validation.validation_strategy} options={VALIDATION_STRATEGIES} onChange={(v) => patchVal({ validation_strategy: v })} width={200} />
              </div>
              {!noTasksToSplit && (
                <div style={{ maxWidth: 420 }}>
                  <Slider
                    label="Parallel TeamCity builds"
                    value={validation.builds}
                    onChange={(v) => patchL({ maxParallelTeamCityBuilds: v })}
                    min={validation.bounds.min}
                    max={validation.bounds.max}
                    recommended={validation.bounds.recommended}
                    hint={buildSplitHint(validation)}
                  />
                </div>
              )}
              <button className="disclosure" onClick={() => patchL({ advVal: !launch.advVal })}>
                <span className={launch.advVal ? "chev open" : "chev"}>▸</span>
                Advanced settings
              </button>
              {launch.advVal && (
                <div className="subpanel">
                  <div className="field-grid">
                    <Sel label="Clone method" value={form.validation.clone_method} options={CLONE_METHODS} onChange={(v) => patchVal({ clone_method: v })} width={140} />
                    <NumberField label="Docker repair attempts" value={form.validation.max_docker_repair_attempts} onChange={(v) => patchVal({ max_docker_repair_attempts: v })} width={180} {...LIMITS.maxDockerRepairAttempts} />
                  </div>
                  <ImageSavingFields validation={form.validation} onChange={patchVal} />
                  <ReuseExistingTasksToggle
                    on={launch.reuseExistingTasks}
                    onChange={() => patchL({ reuseExistingTasks: !launch.reuseExistingTasks })}
                    hint="A task already accepted under this strategy, in any dataset, takes over that result without being validated, including one removed and collected again. Turn off to validate every pending task from scratch, e.g. after the Dockerfile generation changed."
                  />
                </div>
              )}
            </div>
          )}
        </>
      )}
    </Modal>
  );
}

function ReuseExistingTasksToggle({ on, onChange, hint }: { on: boolean; onChange: () => void; hint: string }) {
  return (
    <div className="col" style={{ gap: 4 }}>
      <label className="toggle-line" onClick={onChange}>
        <Toggle on={on} onChange={onChange} />
        <span>Reuse existing tasks</span>
      </label>
      <span className="muted" style={{ fontSize: 12 }}>
        {hint}
      </span>
    </div>
  );
}

// Local field helpers (kept here to avoid over-generalising the shared Field).
function Sel<T extends string>({ label, value, options, onChange, width }: { label: string; value: T; options: readonly T[]; onChange: (v: T) => void; width?: number }) {
  return (
    <Field label={label} style={{ maxWidth: width ?? 180 }}>
      <select className="select" value={value} onChange={(e) => onChange(e.target.value as T)}>
        {options.map((o) => (
          <option key={o} value={o}>
            {o}
          </option>
        ))}
      </select>
    </Field>
  );
}
