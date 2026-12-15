import { describe, expect, it } from "vitest";
import type { ValidationJob, ValidationJobStatus } from "../api/types";
import { canRestart, hasResumableBuilds, newestPerBatch } from "./buildControl";

function job(id: string, batch: string | null, status: ValidationJobStatus, createdAt: string): ValidationJob {
  return {
    id,
    pipelineRunId: "run",
    taskInstanceId: batch,
    status,
    createdAt,
    updatedAt: createdAt,
    errorMessage: null,
    webUrl: null,
  };
}

describe("build control", () => {
  it("offers a restart only on the newest ended build of a batch", () => {
    const jobs = [
      job("1", "a", "CANCELLED", "2026-10-14T10:00:00Z"),
      job("2", "a", "FAILED", "2026-10-14T11:00:00Z"),
      job("3", "b", "RUNNING", "2026-10-14T10:00:00Z"),
    ];
    const newest = newestPerBatch(jobs);

    expect(jobs.filter((j) => canRestart(j, newest)).map((j) => j.id)).toEqual(["2"]);
  });

  it("offers no restart on a successful build", () => {
    const jobs = [job("1", "a", "SUCCESS", "2026-10-14T10:00:00Z")];

    expect(canRestart(jobs[0], newestPerBatch(jobs))).toBe(false);
  });

  it("offers no restart on a build that predates status tracking", () => {
    const jobs = [job("1", "a", "UNKNOWN", "2026-10-14T10:00:00Z")];

    expect(canRestart(jobs[0], newestPerBatch(jobs))).toBe(false);
  });

  it("has something to resume once the newest build of a batch was stopped", () => {
    expect(
      hasResumableBuilds([
        job("1", "a", "SUCCESS", "2026-10-14T10:00:00Z"),
        job("2", "b", "CANCELLED", "2026-10-14T10:00:00Z"),
      ]),
    ).toBe(true);
  });

  it("has nothing to resume when a stopped batch was already restarted", () => {
    expect(
      hasResumableBuilds([
        job("1", "a", "CANCELLED", "2026-10-14T10:00:00Z"),
        job("2", "a", "RUNNING", "2026-10-14T11:00:00Z"),
      ]),
    ).toBe(false);
  });
});
