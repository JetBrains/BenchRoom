import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { api, ApiError, TOKEN_CHECK_FAILED } from "./client";
import type { TaskInstanceSummary } from "./types";

// The real logger needs a window; this suite runs without one.
vi.mock("../logger", () => ({ logger: { error: vi.fn(), warn: vi.fn(), info: vi.fn(), debug: vi.fn() } }));

const PAGE_SIZE = 500;

function tasks(count: number, from = 0): TaskInstanceSummary[] {
  return Array.from({ length: count }, (_, i) => ({ instance_id: `task-${from + i}` }) as TaskInstanceSummary);
}

/** Serves `total` instances in whatever pages the caller asks for, recording every URL. */
function serve(total: number, urls: string[]) {
  return vi.fn(async (url: string) => {
    urls.push(url);
    const params = new URL(url, "http://test").searchParams;
    const limit = Number(params.get("limit"));
    const offset = Number(params.get("offset"));
    const page = tasks(Math.max(0, Math.min(limit, total - offset)), offset);
    return { ok: true, status: 200, text: async () => JSON.stringify(page) } as Response;
  });
}

describe("paging the task-instance list routes", () => {
  let urls: string[];

  beforeEach(() => {
    urls = [];
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("walks every page and concatenates them in order", async () => {
    vi.stubGlobal("fetch", serve(PAGE_SIZE * 3, urls));

    const rows = await api.getBatchTaskPage("batch-1", PAGE_SIZE * 2 + 7);

    expect(rows).toHaveLength(PAGE_SIZE * 2 + 7);
    expect(rows[0].instance_id).toBe("task-0");
    expect(rows.at(-1)?.instance_id).toBe(`task-${PAGE_SIZE * 2 + 6}`);
    expect(urls).toHaveLength(3);
    for (const url of urls) expect(url).toContain("/task-instances/batch/batch-1/summaries");
  });

  it("asks for one more page when the last one is exactly full", async () => {
    vi.stubGlobal("fetch", serve(PAGE_SIZE, urls));

    expect(await api.getBatchTaskPage("batch-1", PAGE_SIZE + 20)).toHaveLength(PAGE_SIZE);
    expect(urls).toHaveLength(2);
  });

  it("keeps the status filter on every page", async () => {
    vi.stubGlobal("fetch", serve(PAGE_SIZE + 1, urls));

    await api.getBatchTaskPage("batch-1", PAGE_SIZE + 1, "PENDING");

    expect(urls).toHaveLength(2);
    for (const url of urls) expect(url).toContain("status=PENDING");
    expect(urls[1]).toContain(`offset=${PAGE_SIZE}`);
  });

  it("fetches only the first page when a bounded count is asked for", async () => {
    vi.stubGlobal("fetch", serve(1000, urls));

    const page = await api.getCollectionTaskPage("col-1", 50);

    expect(page).toHaveLength(50);
    expect(urls).toEqual(["/api/task-instances/collection/col-1/summaries?limit=50&offset=0"]);
  });

  it("grows the request as the caller asks for more", async () => {
    vi.stubGlobal("fetch", serve(1000, urls));

    expect(await api.getCollectionTaskPage("col-1", 150)).toHaveLength(150);
    expect(urls).toEqual(["/api/task-instances/collection/col-1/summaries?limit=150&offset=0"]);
  });

  it("walks pages when the count exceeds one page", async () => {
    vi.stubGlobal("fetch", serve(1000, urls));

    const page = await api.getCollectionTaskPage("col-1", PAGE_SIZE + 20);

    expect(page).toHaveLength(PAGE_SIZE + 20);
    expect(urls).toHaveLength(2);
    expect(urls[1]).toContain(`limit=20&offset=${PAGE_SIZE}`);
  });

  it("stops early when the collection is smaller than the count asked for", async () => {
    vi.stubGlobal("fetch", serve(12, urls));

    expect(await api.getCollectionTaskPage("col-1", 50)).toHaveLength(12);
    expect(urls).toHaveLength(1);
  });

  it("returns nothing for an empty batch after a single request", async () => {
    vi.stubGlobal("fetch", serve(0, urls));

    expect(await api.getBatchTaskPage("batch-1", 50)).toEqual([]);
    expect(urls).toHaveLength(1);
  });

  it("fetches bounded batch summaries and preserves the status filter", async () => {
    vi.stubGlobal("fetch", serve(1000, urls));

    expect(await api.getBatchTaskPage("batch/1", 50, "PENDING")).toHaveLength(50);
    expect(urls).toEqual(["/api/task-instances/batch/batch%2F1/summaries?status=PENDING&limit=50&offset=0"]);
  });
});

describe("removing a task from a collection", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("sends a DELETE for that task in that collection", async () => {
    const requests: { url: string; method?: string }[] = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string, init?: RequestInit) => {
        requests.push({ url, method: init?.method });
        return { ok: true, status: 204, text: async () => "" } as Response;
      }),
    );

    await api.removeCollectionTask("nightly", "owner_repo-1");

    expect(requests).toEqual([{ url: "/api/collections/nightly/task-instances/owner_repo-1", method: "DELETE" }]);
  });
});

describe("the tasks a new validation run may take", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("are the dataset's validation candidates, on every page", async () => {
    const urls: string[] = [];
    vi.stubGlobal("fetch", serve(PAGE_SIZE + 3, urls));

    expect(await api.getCollectionValidationCandidates("col-1", 2 * PAGE_SIZE)).toHaveLength(PAGE_SIZE + 3);
    expect(urls).toHaveLength(2);
    for (const url of urls) expect(url).toContain("/task-instances/collection/col-1/validation-candidates?limit=");
  });
});

describe("error responses", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  function respondWith(status: number, body: unknown) {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => ({ ok: false, status, text: async () => JSON.stringify(body) }) as Response),
    );
  }

  it("carries the orchestrator's error code so a failed token check can be told apart", async () => {
    respondWith(400, { error: "Couldn't verify the LiteLLM token (HTTP 401). Check it in Settings or try again later.", code: TOKEN_CHECK_FAILED });

    const error = await api.startValidation({} as never).catch((e: unknown) => e);

    expect(error).toBeInstanceOf(ApiError);
    expect((error as ApiError).code).toBe(TOKEN_CHECK_FAILED);
    expect((error as ApiError).message).toBe("Couldn't verify the LiteLLM token (HTTP 401). Check it in Settings or try again later.");
  });

  it("leaves the code null on errors that have none", async () => {
    respondWith(400, { error: "No such preset" });

    const error = await api.startSearch({} as never).catch((e: unknown) => e);

    expect((error as ApiError).code).toBeNull();
  });
});
