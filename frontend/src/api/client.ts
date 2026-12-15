import { logger } from "../logger";
import type {
  Collection,
  CreateCollectionRequest,
  UpdateCollectionTagRequest,
  Preset,
  PipelineRun,
  RunConfig,
  BuiltInPreset,
  StartSearchRunRequest,
  StartRunResponse,
  TaskInstance,
  TaskInstanceSummary,
  TaskInstanceStats,
  TaskStatus,
  ValidationJob,
  StartValidationRunRequest,
  MeResponse,
  HarborExportCheckResponse,
  BuildControlRequest,
  LaunchedBuildsResponse,
  StoppedBuildsResponse,
} from "./types";

// All requests go to `/api`, which Vite proxies to the orchestrator in dev and
// a reverse proxy routes to the orchestrator in a deployment. Kept relative on purpose.
const BASE = "/api";

/** Set by the orchestrator only on errors a client has to tell apart from the rest. */
export const TOKEN_CHECK_FAILED = "TOKEN_CHECK_FAILED";

export class ApiError extends Error {
  status: number;
  code: string | null;
  constructor(status: number, message: string, code: string | null = null) {
    super(message);
    this.status = status;
    this.code = code;
    this.name = "ApiError";
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const method = init?.method ?? "GET";
  let res: Response;
  try {
    res = await fetch(`${BASE}${path}`, {
      headers: { "Content-Type": "application/json" },
      ...init,
    });
  } catch (err) {
    logger.error(`Network error: ${method} ${path}`, err);
    throw err;
  }

  const text = await res.text();
  const body = text ? safeJsonParse(text) : null;

  if (!res.ok) {
    const message =
      (body && typeof body === "object" && "error" in body
        ? String((body as { error: unknown }).error)
        : null) ?? `Request failed (${res.status})`;
    const code =
      body && typeof body === "object" && "code" in body && typeof (body as { code: unknown }).code === "string"
        ? (body as { code: string }).code
        : null;
    logger.error(`API ${res.status}: ${method} ${path}`, message);
    throw new ApiError(res.status, message, code);
  }

  return body as T;
}

function safeJsonParse(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return text;
  }
}

function statusQuery(status?: TaskStatus): string {
  return status ? `?status=${encodeURIComponent(status)}` : "";
}

/**
 * The list routes cap every response, so a count larger than one page is walked. Only the page is
 * ever resident on the orchestrator, which is the point: it used to build the whole collection.
 */
const PAGE_SIZE = 500;

async function pagesUpTo<T>(path: string, query: string, max: number): Promise<T[]> {
  const collected: T[] = [];
  const separator = query ? "&" : "?";
  while (collected.length < max) {
    const want = Math.min(PAGE_SIZE, max - collected.length);
    const page = await request<T[]>(
      `${path}${query}${separator}limit=${want}&offset=${collected.length}`,
    );
    collected.push(...page);
    if (page.length < want) break;
  }
  return collected;
}

export const api = {
  getMe(): Promise<MeResponse> {
    return request<MeResponse>(`/me`);
  },

  // ---- Runs ----
  listRuns(limit = 50): Promise<PipelineRun[]> {
    return request<PipelineRun[]>(`/runs?limit=${limit}`);
  },

  getRun(id: string): Promise<PipelineRun> {
    return request<PipelineRun>(`/runs/${encodeURIComponent(id)}`);
  },

  listRunsByTag(tag: string): Promise<PipelineRun[]> {
    return request<PipelineRun[]>(`/runs/tag/${encodeURIComponent(tag)}`);
  },

  getValidationJobs(runId: string): Promise<ValidationJob[]> {
    return request<ValidationJob[]>(`/runs/${encodeURIComponent(runId)}/jobs`);
  },

  startSearch(payload: StartSearchRunRequest): Promise<StartRunResponse> {
    return request<StartRunResponse>(`/runs/search`, {
      method: "POST",
      body: JSON.stringify(payload),
    });
  },

  startValidation(payload: StartValidationRunRequest): Promise<StartRunResponse> {
    return request<StartRunResponse>(`/runs/validation`, {
      method: "POST",
      body: JSON.stringify(payload),
    });
  },

  // ---- TeamCity build control ----
  // Stopping returns a build's running tasks to Pending; restart and resume pick them up again.
  stopBuild(buildId: string): Promise<void> {
    return request<void>(`/builds/${encodeURIComponent(buildId)}/stop`, { method: "POST" });
  },

  restartBuild(buildId: string, payload: BuildControlRequest): Promise<LaunchedBuildsResponse> {
    return request<LaunchedBuildsResponse>(`/builds/${encodeURIComponent(buildId)}/restart`, {
      method: "POST",
      body: JSON.stringify(payload),
    });
  },

  stopRun(runId: string): Promise<StoppedBuildsResponse> {
    return request<StoppedBuildsResponse>(`/runs/${encodeURIComponent(runId)}/stop`, { method: "POST" });
  },

  resumeRun(runId: string, payload: BuildControlRequest): Promise<LaunchedBuildsResponse> {
    return request<LaunchedBuildsResponse>(`/runs/${encodeURIComponent(runId)}/resume`, {
      method: "POST",
      body: JSON.stringify(payload),
    });
  },

  pauseCollection(collectionId: string): Promise<StoppedBuildsResponse> {
    return request<StoppedBuildsResponse>(`/collections/${encodeURIComponent(collectionId)}/pause`, { method: "POST" });
  },

  resumeCollection(collectionId: string, payload: BuildControlRequest): Promise<LaunchedBuildsResponse> {
    return request<LaunchedBuildsResponse>(`/collections/${encodeURIComponent(collectionId)}/resume`, {
      method: "POST",
      body: JSON.stringify(payload),
    });
  },

  // ---- Collections ----
  listCollections(): Promise<Collection[]> {
    return request<Collection[]>(`/collections`);
  },

  getCollection(collectionId: string): Promise<Collection> {
    return request<Collection>(`/collections/${encodeURIComponent(collectionId)}`);
  },

  createCollection(payload: CreateCollectionRequest): Promise<Collection> {
    return request<Collection>(`/collections`, {
      method: "POST",
      body: JSON.stringify(payload),
    });
  },

  updateCollectionTag(collectionId: string, payload: UpdateCollectionTagRequest): Promise<boolean> {
    return request<boolean>(`/collections/${encodeURIComponent(collectionId)}`, {
      method: "PUT",
      body: JSON.stringify(payload),
    });
  },

  // ---- Task instances ----
  /** The first [count] instances, for a list that grows on demand instead of loading everything. */
  getCollectionTaskPage(collectionId: string, count: number, status?: TaskStatus): Promise<TaskInstanceSummary[]> {
    return pagesUpTo(
      `/task-instances/collection/${encodeURIComponent(collectionId)}/summaries`,
      statusQuery(status),
      count,
    );
  },

  /** The pending tasks a new validation run may take: those no run holds, and those a stopped or failed build left. */
  getCollectionValidationCandidates(collectionId: string, count: number): Promise<TaskInstanceSummary[]> {
    return pagesUpTo(`/task-instances/collection/${encodeURIComponent(collectionId)}/validation-candidates`, "", count);
  },

  getBatchTaskPage(batchId: string, count: number, status?: TaskStatus): Promise<TaskInstanceSummary[]> {
    return pagesUpTo(
      `/task-instances/batch/${encodeURIComponent(batchId)}/summaries`,
      statusQuery(status),
      count,
    );
  },

  /** The tasks a search run found, as opposed to everything in its dataset. */
  getSearchRunTaskPage(runId: string, count: number, status?: TaskStatus): Promise<TaskInstanceSummary[]> {
    return pagesUpTo(
      `/task-instances/search-run/${encodeURIComponent(runId)}/summaries`,
      statusQuery(status),
      count,
    );
  },

  /**
   * The dataset file for a collection. A URL, not a fetch: the browser downloads it itself, so the
   * file never passes through JS and a second click costs a second download, not a second copy.
   */
  datasetDownloadUrl(collectionId: string, status?: TaskStatus): string {
    return `${BASE}/collections/${encodeURIComponent(collectionId)}/dataset${statusQuery(status)}`;
  },

  /** The accepted tasks as a zip of Harbor task directories; a URL for the same reason as the JSON. */
  harborDownloadUrl(collectionId: string): string {
    return `${BASE}/collections/${encodeURIComponent(collectionId)}/dataset?format=harbor`;
  },

  /**
   * Asked before the Harbor download: a link alone can't show why the backend refused it, the
   * browser would only report a failed download.
   */
  checkHarborExport(collectionId: string): Promise<HarborExportCheckResponse> {
    return request<HarborExportCheckResponse>(
      `/collections/${encodeURIComponent(collectionId)}/dataset/harbor-check`,
    );
  },

  getCollectionTaskStats(collectionId: string): Promise<TaskInstanceStats> {
    return request<TaskInstanceStats>(
      `/task-instances/collection/${encodeURIComponent(collectionId)}/stats`,
    );
  },

  /** Each repository of the collection's tasks once, sorted. */
  listCollectionRepositories(collectionId: string, status?: TaskStatus): Promise<string[]> {
    return request<string[]>(
      `/task-instances/collection/${encodeURIComponent(collectionId)}/repositories${statusQuery(status)}`,
    );
  },

  getBatchTaskStats(batchId: string): Promise<TaskInstanceStats> {
    return request<TaskInstanceStats>(`/task-instances/batch/${encodeURIComponent(batchId)}/stats`);
  },

  getSearchRunTaskStats(runId: string): Promise<TaskInstanceStats> {
    return request<TaskInstanceStats>(`/task-instances/search-run/${encodeURIComponent(runId)}/stats`);
  },

  getTaskInstance(id: string): Promise<TaskInstance> {
    return request<TaskInstance>(`/task-instances/${encodeURIComponent(id)}`);
  },

  // ---- Presets ----
  listPresets(): Promise<Preset[]> {
    return request<Preset[]>(`/presets`);
  },

  getPresetByName(name: string): Promise<Preset> {
    return request<Preset>(`/presets/name/${encodeURIComponent(name)}`);
  },

  listBuiltInPresets(): Promise<BuiltInPreset[]> {
    return request<BuiltInPreset[]>(`/presets/built-in`);
  },

  getRunConfig(runId: string): Promise<RunConfig> {
    return request<RunConfig>(`/runs/${encodeURIComponent(runId)}/config`);
  },

  createPreset(payload: unknown): Promise<Preset> {
    return request<Preset>(`/presets`, {
      method: "POST",
      body: JSON.stringify(payload),
    });
  },

  updatePreset(id: string, payload: unknown): Promise<Preset> {
    return request<Preset>(`/presets/${encodeURIComponent(id)}`, {
      method: "PUT",
      body: JSON.stringify(payload),
    });
  },

  removeCollectionTask(collectionId: string, taskInstanceId: string): Promise<void> {
    return request<void>(
      `/collections/${encodeURIComponent(collectionId)}/task-instances/${encodeURIComponent(taskInstanceId)}`,
      { method: "DELETE" },
    );
  },

  deletePreset(id: string): Promise<void> {
    return request<void>(`/presets/${encodeURIComponent(id)}`, {
      method: "DELETE",
    });
  },
};
