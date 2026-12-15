# Orchestrator — User Guide

## Source snapshot status

This repository is a source-only snapshot, not a supported runnable release. The service and
frontend are not expected to build or run as checked in; no hosted instance, worker pool,
credentials, or deployment is supplied. The descriptions below explain the architecture and API
responsibilities, not a tested setup procedure.

## What the orchestrator does

The orchestrator is the control plane for collection runs. The `collection-pipeline` module
performs repository search, task generation, and validation; the orchestrator stores run
configuration and task state, exposes REST endpoints, and receives worker callbacks. An optional
TeamCity adapter can schedule worker builds when an operator configures it. Disabling that adapter
selects a no-op scheduler and does not start local workers.

## Core concepts

| Concept | Meaning |
|---|---|
| Preset | Reusable pipeline settings that can be copied into a run configuration. |
| Run config | Immutable settings captured when a run starts. |
| Collection | A logical group of task instances; search runs can add tasks to it. |
| Task instance | A repository change represented as a task, with source revision, patches, tests, and validation state. |
| Pipeline run | One search or validation invocation, identified independently from its collection. |
| Validation batch | A group of pending tasks that a worker claims and validates. |
| Build record | Scheduler-related lifecycle state; the current concrete adapter uses TeamCity build IDs and webhooks. |

See [configuration and run configs](config_presets_and_run_configs.md) for how presets and
immutable run settings are represented.

## High-level flow

1. A caller requests a search or validation run using a preset and run parameters.
2. The orchestrator stores the run and its effective configuration.
3. A configured scheduler may start a worker; otherwise no worker is started automatically.
4. A worker runs `collection-pipeline` in remote mode, reads run configuration and claims work over the orchestrator API, then reports results.
5. The orchestrator stores task state and exposes run, collection, and dataset endpoints to clients.

The local CLI path uses filesystem storage and does not require the orchestrator database. The remote
worker path uses HTTP adapters and the orchestrator's persistence layer. See
[collection-pipeline configuration](../collection-pipeline-config.md) for the local/remote
configuration boundary.

## Authentication and integrations

Authentication can be disabled for local development or enabled with configured Google-token and
Basic-auth verification. Authentication-disabled mode is not safe for an untrusted network, and
identity verification is separate from authorization. See [authentication notes](authentication.md).

TeamCity is an optional scheduler integration, not a required part of repository search or local
validation. Its API and webhook settings must refer to an operator-owned instance; see
[TeamCity build tracking](teamcity_build_tracking.md). No credentials or service endpoints are
provided here.

## API and implementation entry points

- `orchestrator/src/main/kotlin/org/jetbrains/research/benchmark/assistant/orchestrator/api/` — REST routes.
- `orchestrator/src/main/kotlin/org/jetbrains/research/benchmark/assistant/orchestrator/service/` — run, collection, task, and scheduler coordination.
- `orchestrator/src/main/kotlin/org/jetbrains/research/benchmark/assistant/orchestrator/persistence/` — database entities and repositories.
- `collection-pipeline/src/main/kotlin/org/jetbrains/research/benchmark/assistant/orchestrator/client/` — worker-side HTTP client and callbacks.

The repository's root README describes the source snapshot and its known build limitations. Do not
treat this document as deployment guidance or publication/security approval.