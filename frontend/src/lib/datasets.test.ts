import { describe, expect, it } from "vitest";
import type { Collection, PipelineRun } from "../api/types";
import { summarizeDatasets } from "./datasets";

const TESTER_EMAIL = "tester@example.com";

function collection(id: string, tag: string, createdAt = "2026-07-01T00:00:00Z"): Collection {
  return { id, tag, ownerEmail: TESTER_EMAIL, createdAt, updatedAt: createdAt };
}

function run(id: string, collectionId: string, createdAt: string): PipelineRun {
  return {
    id,
    collection: collection(collectionId, `tag-${collectionId}`),
    parameters: null,
    ownerEmail: TESTER_EMAIL,
    createdAt,
    updatedAt: createdAt,
  };
}

describe("summarizeDatasets", () => {
  it("counts the runs that wrote to each dataset", () => {
    const summaries = summarizeDatasets(
      [collection("col-a", "nightly"), collection("col-b", "weekly")],
      [
        run("r3", "col-a", "2026-08-03T00:00:00Z"),
        run("r2", "col-b", "2026-08-02T00:00:00Z"),
        run("r1", "col-a", "2026-08-01T00:00:00Z"),
      ],
    );

    expect(summaries.map((s) => [s.collection.tag, s.runs, s.latest])).toEqual([
      ["nightly", 2, "2026-08-03T00:00:00Z"],
      ["weekly", 1, "2026-08-02T00:00:00Z"],
    ]);
  });

  // The list comes from /collections, so a dataset nothing has run against lately
  // is still a dataset — the old runs-only derivation made it disappear.
  it("keeps a dataset no run touched, dated by its own creation", () => {
    const summaries = summarizeDatasets([collection("col-a", "untouched", "2026-06-01T00:00:00Z")], []);

    expect(summaries).toEqual([
      { collection: collection("col-a", "untouched", "2026-06-01T00:00:00Z"), runs: 0, latest: "2026-06-01T00:00:00Z" },
    ]);
  });

  it("sorts by the most recent activity, newest first", () => {
    const summaries = summarizeDatasets(
      [
        collection("col-old", "stale", "2026-01-01T00:00:00Z"),
        collection("col-new", "fresh", "2026-01-02T00:00:00Z"),
      ],
      [run("r1", "col-old", "2026-08-09T00:00:00Z")],
    );

    expect(summaries.map((s) => s.collection.tag)).toEqual(["stale", "fresh"]);
  });

  // The dataset list and the runs list are two requests; a search started between
  // them produces a run whose dataset isn't in the list yet.
  it("ignores a run whose dataset arrived too late to be listed", () => {
    const summaries = summarizeDatasets([collection("col-a", "nightly")], [run("r1", "col-unlisted", "2026-08-01T00:00:00Z")]);

    expect(summaries.map((s) => [s.collection.tag, s.runs])).toEqual([["nightly", 0]]);
  });

  it("has nothing to show before the first dataset", () => {
    expect(summarizeDatasets([], [])).toEqual([]);
  });
});
