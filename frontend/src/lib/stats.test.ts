import { describe, expect, it } from "vitest";
import type { TaskInstance, TaskStatus } from "../api/types";
import { computeStats, describeStats, statsFromTallies } from "./stats";

function task(status: TaskStatus, repo = "org/repo"): TaskInstance {
  return {
    instance_id: `${repo}__1`,
    status,
    change_id: "1",
    repo,
    base_commit: "abc",
    patch: "",
    problem_statement: "",
    created_at: "2026-08-01T00:00:00Z",
  };
}

describe("computeStats", () => {
  it("counts each status and derives the processed split", () => {
    const stats = computeStats([
      task("PENDING"),
      task("RUNNING"),
      task("SUCCESS"),
      task("SUCCESS"),
      task("FAILED"),
    ]);
    expect(stats).toMatchObject({
      total: 5,
      pending: 1,
      running: 1,
      accepted: 2,
      rejected: 1,
      processed: 3,
      processedPct: 60,
      acceptedPct: 40,
    });
  });

  // A rejected task is progress: it has been through validation, which is what
  // the bars fill to — only the accepted share of that fill is the verdict.
  it("counts a rejected task as processed", () => {
    const stats = computeStats([task("FAILED"), task("FAILED")]);
    expect(stats.processed).toBe(2);
    expect(stats.processedPct).toBe(100);
    expect(stats.acceptedPct).toBe(0);
    expect(stats.allDone).toBe(true);
  });

  it("counts distinct repositories, not tasks", () => {
    const stats = computeStats([
      task("SUCCESS", "org/a"),
      task("FAILED", "org/a"),
      task("PENDING", "org/b"),
    ]);
    expect(stats.projects).toBe(2);
  });

  it("ignores a task with no repository in the project count", () => {
    const withoutRepo = { ...task("SUCCESS"), repo: "" };
    expect(computeStats([withoutRepo]).projects).toBe(0);
  });

  it("is all zeroes and not done for an empty list", () => {
    expect(computeStats([])).toEqual({
      total: 0,
      pending: 0,
      running: 0,
      accepted: 0,
      rejected: 0,
      processed: 0,
      processedPct: 0,
      acceptedPct: 0,
      projects: 0,
      anyRunning: false,
      allDone: false,
    });
  });

  it("is not done while anything is still pending or running", () => {
    expect(computeStats([task("SUCCESS"), task("PENDING")]).allDone).toBe(false);
    expect(computeStats([task("SUCCESS"), task("RUNNING")]).allDone).toBe(false);
    expect(computeStats([task("SUCCESS"), task("RUNNING")]).anyRunning).toBe(true);
    expect(computeStats([task("SUCCESS"), task("PENDING")]).anyRunning).toBe(false);
  });
});

describe("describeStats", () => {
  it("breaks every count out so the headline number is never the only one", () => {
    const stats = computeStats([task("SUCCESS"), task("FAILED"), task("RUNNING"), task("PENDING")]);
    expect(describeStats(stats)).toBe("1 accepted · 1 rejected · 1 running · 1 pending");
  });

  it("says No tasks rather than a row of zeroes", () => {
    expect(describeStats(computeStats([]))).toBe("No tasks");
  });
});

describe("statsFromTallies", () => {
  it("derives the same shape computeStats does from the equivalent rows", () => {
    const rows = [
      task("PENDING"),
      task("RUNNING"),
      task("SUCCESS"),
      task("SUCCESS"),
      task("FAILED"),
      task("PENDING", "org/other"),
    ];

    expect(
      statsFromTallies({ total: 6, pending: 2, running: 1, success: 2, failed: 1, projects: 2 }),
    ).toEqual(computeStats(rows));
  });

  it("reports nothing running and nothing done for an empty collection", () => {
    expect(
      statsFromTallies({ total: 0, pending: 0, running: 0, success: 0, failed: 0, projects: 0 }),
    ).toMatchObject({ total: 0, anyRunning: false, allDone: false, processedPct: 0 });
  });

  it("is done once every task is accepted or rejected", () => {
    expect(
      statsFromTallies({ total: 4, pending: 0, running: 0, success: 3, failed: 1, projects: 1 }),
    ).toMatchObject({ processed: 4, allDone: true, processedPct: 100 });
  });
});
