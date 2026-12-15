import { describe, expect, it } from "vitest";
import type { Collection, PipelineRun, PipelineRunParameters } from "../api/types";
import { launchFromRun, meansAllPending, searchCollectionTarget, seededTaskCount, startingPreset } from "./launch";
import { MAX_TASKS_PER_RUN } from "./validationBatching";
import { DEFAULT_RUN_DEFAULTS } from "./settings";

const TESTER_EMAIL = "tester@example.com";

function run(parameters: Partial<PipelineRunParameters> | null, tag = "nightly"): PipelineRun {
  return {
    id: "run-1",
    collection: { id: "col-1", tag, ownerEmail: TESTER_EMAIL, createdAt: "2026-08-01T00:00:00Z", updatedAt: "2026-08-01T00:00:00Z" },
    parameters: parameters && {
      presetName: "default",
      searchParameters: null,
      validationParameters: null,
      specificCommitHashes: [],
      specificPrNumbers: [],
      specificRepoIdentifiers: [],
      ...parameters,
    },
    ownerEmail: TESTER_EMAIL,
    createdAt: "2026-08-01T00:00:00Z",
    updatedAt: "2026-08-01T00:00:00Z",
  };
}

describe("launchFromRun", () => {
  it("takes a search run's own parameters rather than the launcher defaults", () => {
    const launch = launchFromRun(
      run({
        searchParameters: { maxTasksToFind: 750 },
        specificRepoIdentifiers: ["JetBrains/kotlin"],
        specificPrNumbers: [11, 12],
      }),
    );

    expect(launch).toMatchObject({
      type: "search",
      fromRunId: "run-1",
      collectionTag: "nightly",
      collectionId: "col-1",
      maxTasksToFind: 750,
      repoMode: "specific",
      changeMode: "specific",
      specificRepos: ["JetBrains/kotlin"],
      specificPrNumbers: ["11", "12"],
    });
    expect(launch.maxTasksToFind).not.toBe(DEFAULT_RUN_DEFAULTS.maxTasksToFind);
  });

  it("takes a validation run's own parameters", () => {
    expect(
      launchFromRun(
        run({
          validationParameters: {
            maxTasksToValidate: 200,
            maxParallelTeamCityBuilds: 8,
          },
        }),
      ),
    ).toMatchObject({
      type: "validation",
      maxTasksToValidate: 200,
      maxParallelTeamCityBuilds: 8,
    });
  });

  // Runs from before the per-run task limit spell "no ceiling" as null. Re-running one has
  // to mean the same thing, which is now the per-run maximum — the dataset's own pending
  // count then trims it to whatever it still has.
  it("re-runs an unbounded validation run at the per-run maximum", () => {
    expect(
      launchFromRun(
        run({
          validationParameters: {
            maxTasksToValidate: null,
            maxParallelTeamCityBuilds: 2,
          },
        }),
      ),
    ).toMatchObject({ maxTasksToValidate: MAX_TASKS_PER_RUN, maxParallelTeamCityBuilds: 2 });
  });

  // The 0 a preset saved before the count became mandatory is not a run of no tasks.
  it("reads a stored zero as all-pending, not as a task count", () => {
    expect(meansAllPending(0)).toBe(true);
    expect(meansAllPending(null)).toBe(true);
    expect(meansAllPending(1)).toBe(false);
    expect(seededTaskCount(0)).toBe(MAX_TASKS_PER_RUN);
    expect(seededTaskCount(null)).toBe(MAX_TASKS_PER_RUN);
    expect(seededTaskCount(200)).toBe(200);
  });

  it("re-runs a bounded validation run against its own count", () => {
    expect(
      launchFromRun(
        run({
          validationParameters: {
            maxTasksToValidate: 200,
            maxParallelTeamCityBuilds: 5,
          },
        }),
      ),
    ).toMatchObject({ maxTasksToValidate: 200, maxParallelTeamCityBuilds: 5 });
  });

  it("falls back to the defaults only for the half the run doesn't have", () => {
    const launch = launchFromRun(run({ searchParameters: { maxTasksToFind: 750 } }));

    expect(launch.maxTasksToFind).toBe(750);
    expect(launch.maxTasksToValidate).toBe(DEFAULT_RUN_DEFAULTS.maxTasksToValidate);
    expect(launch.maxParallelTeamCityBuilds).toBeNull();
  });

  it("searches by filters when the run named no repositories or changes", () => {
    expect(launchFromRun(run({ searchParameters: { maxTasksToFind: 10 } }))).toMatchObject({
      repoMode: "filters",
      changeMode: "filters",
      specificRepos: [],
      specificPrNumbers: [],
      specificCommits: [],
    });
  });

  it("treats a commit-only run as a specific change scope", () => {
    expect(launchFromRun(run({ specificCommitHashes: ["abc1234"] }))).toMatchObject({
      changeMode: "specific",
      specificCommits: ["abc1234"],
    });
  });

  it("re-runs a run that validated from scratch the same way", () => {
    expect(launchFromRun(run({ reuseExistingTasks: false })).reuseExistingTasks).toBe(false);
  });

  it("reuses existing tasks when re-running a run from before the setting", () => {
    expect(launchFromRun(run({})).reuseExistingTasks).toBe(true);
  });

  // A run without stored parameters still wrote to a dataset, and re-running goes back to it.
  it("picks the dataset the run wrote to, even without stored parameters", () => {
    expect(launchFromRun(run(null, "from-collection"))).toMatchObject({
      collectionTag: "from-collection",
      collectionId: "col-1",
    });
  });
});

describe("searchCollectionTarget", () => {
  const ME = "me@example.com";
  const OTHER = "other@example.com";

  function collection(id: string, tag: string, ownerEmail: string): Collection {
    return { id, tag, ownerEmail, createdAt: "2026-08-01T00:00:00Z", updatedAt: "2026-08-01T00:00:00Z" };
  }

  const collections = [collection("mine", "nightly", ME), collection("theirs", "nightly", OTHER), collection("shared", "weekly", OTHER)];

  it("uses a dataset picked from the list as picked, whoever owns it", () => {
    expect(searchCollectionTarget({ collectionTag: "weekly", collectionId: "shared" }, collections, ME)).toEqual({
      type: "use_existing",
      collectionId: "shared",
    });
  });

  it("writes a search loaded from someone else's run to that run's dataset, not the caller's of the same name", () => {
    const theirRun = { ...run(null), collection: collection("theirs", "nightly", OTHER) };

    expect(searchCollectionTarget(launchFromRun(theirRun), collections, ME)).toEqual({
      type: "use_existing",
      collectionId: "theirs",
    });
  });

  it("reads a typed name the caller owns as their own dataset", () => {
    expect(searchCollectionTarget({ collectionTag: " nightly ", collectionId: null }, collections, ME)).toEqual({
      type: "use_existing",
      collectionId: "mine",
    });
  });

  // Another owner's dataset is reachable only by picking it; typing its name asks for one's own.
  it("creates a dataset for a typed name only someone else owns", () => {
    expect(searchCollectionTarget({ collectionTag: "weekly", collectionId: null }, collections, ME)).toEqual({
      type: "create_new",
      collectionTag: "weekly",
    });
  });

  it("creates a dataset for a name nobody has", () => {
    expect(searchCollectionTarget({ collectionTag: "fresh", collectionId: null }, collections, ME)).toEqual({
      type: "create_new",
      collectionTag: "fresh",
    });
  });

  // Without knowing who is asking no dataset can be told to be theirs; the orchestrator then
  // answers a name the caller does own with a conflict rather than writing anywhere unintended.
  it("creates when the caller is unknown", () => {
    expect(searchCollectionTarget({ collectionTag: "nightly", collectionId: null }, collections, null)).toEqual({
      type: "create_new",
      collectionTag: "nightly",
    });
  });
});

describe("startingPreset", () => {
  const preset = (name: string, createdAt = "2026-08-01T00:00:00Z") => ({ name, createdAt });

  it("takes the preset named default wherever the orchestrator lists it", () => {
    expect(startingPreset([preset("gothub-private"), preset("default"), preset("github")])?.name).toBe("default");
  });

  it("takes the oldest default when several owners have one", () => {
    const shared = preset("default", "2026-01-01T00:00:00Z");
    const own = preset("default", "2026-08-01T00:00:00Z");

    expect(startingPreset([own, shared])).toBe(shared);
  });

  it("has no preset to start from without a default, so the built-in defaults are used", () => {
    expect(startingPreset([preset("space"), preset("github")])).toBeUndefined();
    expect(startingPreset([])).toBeUndefined();
  });
});
