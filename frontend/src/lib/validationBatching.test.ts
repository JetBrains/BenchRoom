import { describe, expect, it } from "vitest";
import {
  BUILD_TIME_WARNING_MINUTES,
  MAX_PARALLEL_TC_BUILDS,
  MAX_TASKS_PER_BATCH,
  MAX_TASKS_PER_RUN,
  MIN_TASKS_PER_BATCH,
  TC_BUILD_LIMIT_MINUTES,
  buildBounds,
  estimatedBuildMinutes,
  formatEstimate,
  largestBatchSize,
  resolveValidationSplit,
} from "./validationBatching";

describe("buildBounds", () => {
  it("keeps every batch within the batch ceiling at the fewest builds", () => {
    for (const tasks of [1, 39, 40, 41, 200, 999, MAX_TASKS_PER_RUN]) {
      const { min } = buildBounds(tasks);
      expect(largestBatchSize(tasks, min)).toBeLessThanOrEqual(MAX_TASKS_PER_BATCH);
      // And no fewer would do, where fewer is even an option.
      if (min > 1) expect(largestBatchSize(tasks, min - 1)).toBeGreaterThan(MAX_TASKS_PER_BATCH);
    }
  });

  it("never offers more builds than there are batches of the minimum size", () => {
    expect(buildBounds(4).max).toBe(4);
    expect(buildBounds(9).max).toBe(9);
    expect(buildBounds(1).max).toBe(1);
  });

  it("caps a full run at the parallel build ceiling", () => {
    const { min, max, recommended } = buildBounds(MAX_TASKS_PER_RUN);
    expect(min).toBe(MAX_PARALLEL_TC_BUILDS);
    expect(max).toBe(MAX_PARALLEL_TC_BUILDS);
    expect(recommended).toBe(MAX_PARALLEL_TC_BUILDS);
  });

  it("recommends a two-hour build rather than the fewest builds allowed", () => {
    expect(buildBounds(40).recommended).toBe(4);
    expect(buildBounds(100).recommended).toBe(9);
    expect(buildBounds(200).recommended).toBe(17);
  });

  it("recommends within its own bounds", () => {
    for (let tasks = 0; tasks <= MAX_TASKS_PER_RUN; tasks++) {
      const { min, max, recommended } = buildBounds(tasks);
      expect(min).toBeLessThanOrEqual(max);
      expect(recommended).toBeGreaterThanOrEqual(min);
      expect(recommended).toBeLessThanOrEqual(max);
    }
  });

  it("holds a batch of one task rather than refusing the run", () => {
    expect(buildBounds(1)).toEqual({ min: 1, max: 1, recommended: 1 });
    expect(buildBounds(0).min).toBe(1);
  });

  it("keeps the recommended build under the TeamCity kill for any run size", () => {
    for (let tasks = 1; tasks <= MAX_TASKS_PER_RUN; tasks++) {
      const { recommended } = buildBounds(tasks);
      expect(estimatedBuildMinutes(tasks, recommended)).toBeLessThan(TC_BUILD_LIMIT_MINUTES);
    }
  });

  it("only undersizes batches when the task count leaves no choice", () => {
    for (let tasks = MIN_TASKS_PER_BATCH; tasks <= MAX_TASKS_PER_RUN; tasks++) {
      expect(largestBatchSize(tasks, buildBounds(tasks).max)).toBeGreaterThanOrEqual(MIN_TASKS_PER_BATCH);
    }
  });
});

describe("largestBatchSize", () => {
  it("is the biggest share once the remainder is spread one per batch", () => {
    expect(largestBatchSize(5, 3)).toBe(2);
    expect(largestBatchSize(6, 3)).toBe(2);
    expect(largestBatchSize(7, 3)).toBe(3);
  });
});

describe("estimatedBuildMinutes", () => {
  it("flags a full batch as close to the build limit", () => {
    expect(estimatedBuildMinutes(MAX_TASKS_PER_BATCH, 1)).toBeGreaterThanOrEqual(BUILD_TIME_WARNING_MINUTES);
  });

  it("leaves a recommended run unflagged", () => {
    expect(estimatedBuildMinutes(200, buildBounds(200).recommended)).toBeLessThan(BUILD_TIME_WARNING_MINUTES);
  });
});

describe("formatEstimate", () => {
  it("rounds to ten minutes and drops empty units", () => {
    expect(formatEstimate(120)).toBe("≈2h");
    expect(formatEstimate(100)).toBe("≈1h 40m");
    expect(formatEstimate(30)).toBe("≈30m");
    expect(formatEstimate(34)).toBe("≈30m");
  });
});

describe("resolveValidationSplit", () => {
  const split = (over: Partial<Parameters<typeof resolveValidationSplit>[0]> = {}) =>
    resolveValidationSplit({ availablePending: null, tasks: 100, builds: 9, ...over });

  it("holds a run inside the dataset it validates", () => {
    expect(split({ availablePending: 12, tasks: 500 })).toMatchObject({ cap: 12, tasks: 12 });
  });

  it("holds a run inside the per-run limit when the dataset is larger", () => {
    expect(split({ availablePending: 5_000, tasks: MAX_TASKS_PER_RUN })).toMatchObject({
      cap: MAX_TASKS_PER_RUN,
      tasks: MAX_TASKS_PER_RUN,
    });
  });

  // The seeded default is the per-run maximum, so the cap is what makes it mean
  // "everything this dataset has" — including before the pending count has arrived.
  it("falls back to the per-run limit while the pending count is unknown", () => {
    expect(split({ availablePending: null, tasks: MAX_TASKS_PER_RUN }).tasks).toBe(MAX_TASKS_PER_RUN);
  });

  it("raises a build count too low for the task count", () => {
    // The shape of the bug this came from: a re-run of a small run against a big dataset.
    expect(split({ availablePending: MAX_TASKS_PER_RUN, tasks: MAX_TASKS_PER_RUN, builds: 1 }).builds).toBe(
      MAX_PARALLEL_TC_BUILDS,
    );
  });

  it("lowers a build count too high for the task count", () => {
    expect(split({ availablePending: 4, tasks: 4, builds: MAX_PARALLEL_TC_BUILDS }).builds).toBe(4);
  });

  // The launcher used to open at the most builds allowed: 24 one-task builds for 24 pending.
  it("resolves an unchosen build count to the recommendation", () => {
    expect(split({ availablePending: 24, tasks: MAX_TASKS_PER_RUN, builds: null }).builds).toBe(2);
  });

  it("keeps an unchosen build count on the recommendation whatever the pending count", () => {
    for (const available of [null, 1, 7, 100, 200, 5_000]) {
      const r = split({ availablePending: available, tasks: MAX_TASKS_PER_RUN, builds: null });
      expect(r.builds).toBe(r.bounds.recommended);
    }
  });

  it("never resolves to a request the orchestrator would refuse", () => {
    for (const available of [1, 4, 40, 41, 300, 1_000, 5_000, null]) {
      for (const builds of [1, 9, MAX_PARALLEL_TC_BUILDS, null]) {
        for (const tasks of [1, 40, 999, MAX_TASKS_PER_RUN]) {
          const r = split({ availablePending: available, tasks, builds });
          expect(r.tasks).toBeGreaterThanOrEqual(1);
          expect(r.tasks).toBeLessThanOrEqual(MAX_TASKS_PER_RUN);
          if (available !== null) expect(r.tasks).toBeLessThanOrEqual(available);
          expect(r.builds).toBeGreaterThanOrEqual(1);
          expect(r.builds).toBeLessThanOrEqual(MAX_PARALLEL_TC_BUILDS);
          expect(r.batch).toBeLessThanOrEqual(MAX_TASKS_PER_BATCH);
        }
      }
    }
  });

  it("survives an empty dataset without proposing a zero-task run", () => {
    expect(split({ availablePending: 0, tasks: MAX_TASKS_PER_RUN })).toMatchObject({ tasks: 1, builds: 1 });
  });
});
