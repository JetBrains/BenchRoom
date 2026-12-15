# Orchestrator

A lightweight orchestration layer for the benchmark collection pipeline. It provides a REST API
for run configuration, collections, task state, and worker callbacks. The collection-pipeline
module performs the search and validation work. An optional TeamCity adapter can schedule workers
when an operator configures it.

## Architecture

```
┌────────────────────────────────────────────────────┐
│                  Ktor HTTP Server                  │
│                                                    │
│  /api/collections     → create collections         │
│  /api/presets         → create / look up presets   │
│  /api/runs/search     → start a search run         │
│  /api/runs/validation → start a validation run     │
│  /api/runs            → list / get runs and jobs   │
│  /api/task-instances  → upload / claim / update    │
│  /api/health/live     → liveness probe             │
│  /api/health/ready    → readiness probe            │
└──────────────┬─────────────────────────────────────┘
               │
               ▼
┌────────────────────────────────────────────────────┐
│       OrchestratorService / PipelineRunService     │
│                                                    │
│  Creates runs, stores run configuration,           │
│  tracks task instances and worker state             │
└──────────────┬─────────────────────────────────────┘
               │
       ┌───────┼───────────┐
       ▼       ▼           ▼
  PostgreSQL  optional       collection-pipeline
   (SQLite    TeamCity       (search / validation
   locally)   adapter        worker)
```

### Packages

| Package        | Purpose                                                   |
|----------------|-----------------------------------------------------------|
| `model/`       | Orchestrator-only `request/`, `response/`, `domain/` classes (shared ones live in `common.model`) |
| `persistence/` | Exposed DB layer: `table/` (schema objects), `repository/`, `entity/` (row shapes) |
| `auth/`        | Authentication, caller identity, owner scope              |
| `teamcity/`    | TeamCity REST API client (interface + impl + no-op)       |
| `service/`     | Core orchestration logic                                  |
| `api/`         | Ktor routes and plugins                                   |

### Design notes

- **[User guide](../docs/orchestrator/user_guide.md)** — source-snapshot architecture and API responsibilities; not a deployment or run guide.
- **[Package structure](../docs/orchestrator/package_structure.md)** — which module and package a
  class belongs in: shared vs orchestrator-only classes, `request`/`response`/`domain`, and the
  `table`/`entity`/`repository` split, including when an entity is created.
- **[Configs, presets, and run configs](../docs/orchestrator/config_presets_and_run_configs.md)** —
  why a config is split into an editable preset and the immutable per-run copy a pipeline reads,
  how a run's settings travel with the start-run request, and why that replaced soft-deleting
  configs.
- **[TeamCity build tracking](../docs/orchestrator/teamcity_build_tracking.md)** — how build
  states arrive (TeamCity webhooks), what stopping, restarting, pausing and
  resuming do to builds and tasks, and how to set up the webhook.

## Source-only status

This repository is a source snapshot and is not expected to build or run as-is. The service
supports SQLite for local state and PostgreSQL for a separately configured database; the
configuration and authentication notes in [`local_development.md`](../docs/orchestrator/local_development.md)
describe source behavior, not a supported launch procedure. Disabling TeamCity selects a no-op
scheduler and does not start worker processes. No deployment or worker infrastructure is supplied.
