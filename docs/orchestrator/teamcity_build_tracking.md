# TeamCity build tracking

BenchRoom records a row per TeamCity build it triggers (`builds`). This page covers how that row
learns what TeamCity did with the build, and what users can do with it.

## Where build states come from

| Source | Route / code | Covers |
|---|---|---|
| TeamCity webhook | `POST /api/webhooks/teamcity` | Every build of the build configuration the webhook parameters are set on, the moment it happens |
| Stop from BenchRoom | `POST /api/builds/{id}/stop` and friends | Recorded at once, before TeamCity has killed the agent |
| Pipeline worker | `PUT /api/builds/{id}/status` | Worker-reported completion or early failure, before TeamCity reports its final state |

All of them go through `BuildStateTracker`: the first terminal state wins, so events arriving late
or out of order cannot revive a build that ended. Once a build has ended, the tasks it still held
in `RUNNING` go back to `PENDING`, so a restarted or resumed build picks them up again. A task
keeps what its finished validation stages saved, so the new build continues it at the stage it was
at (Dockerfile validation or the image bake) instead of starting over.

Apart from that report, webhooks are the only source for builds that run normally, so each environment needs its own
TeamCity build configuration (`TEAMCITY_BUILD_CONFIG_ID`): TeamCity sends a project's webhooks to
a single URL. A webhook TeamCity fails to deliver (after `retry_count` retries) leaves the build
in its last known state.

A stop from BenchRoom records `CANCELED` right away, before TeamCity has killed the agent. The
worker cannot take another task in that window: it claims with its own build id
(`?buildId=`, from `env.TEAMCITY_BUILD_ID`), a claim succeeds only while that build is `QUEUED` or
`RUNNING`, and a claimed task is recorded as the claiming build's, so ending the build frees it.
Workers that send no build id (local runs) claim as before; for them the `BUILD_INTERRUPTED`
webhook that follows a stop frees a task taken in that window.

A webhook that is not delivered may leave the recorded build state unchanged; worker callbacks
provide status only for outcomes the worker itself can report. The source snapshot does not
promise automatic reconciliation with TeamCity.

## What users can do

- **Stop** one build, or a whole run (`POST /api/runs/{id}/stop`).
- **Restart** a stopped or failed build (`POST /api/builds/{id}/restart`): a new build for the
  same run and batch. It validates only the batch's `PENDING` tasks; tasks that already have a
  verdict are not validated again. A successful build cannot be restarted. If a validation build
  succeeds with tasks still `PENDING`, those tasks lose their batch and build, so the dataset's
  next validation run takes them. Repeating a search is what a new run is for.
- **Pause / resume** a dataset (`POST /api/collections/{collectionId}/pause|resume`) or **resume** a
  run (`POST /api/runs/{id}/resume`). Resume restarts each batch whose newest build was stopped or
  failed and still has `PENDING` tasks, so it continues the same tasks with the same split.

Restart and resume take `{"envParameters": {...}}` like a run start, since BenchRoom never stores
user tokens.

Each run carries a `status` derived from the newest build of each batch (a restart replaces the
build it restarted). The first that applies wins: `NOT_STARTED` (no builds), `RUNNING`, `QUEUED`,
`FINISHED` (at least one batch succeeded, whatever happened to the others), `FAILED`, `STOPPED`,
`UNKNOWN`. A `FINISHED` run may still have failed or stopped batches with tasks to resume; its page
shows them.

## Configure a TeamCity webhook

This describes an optional integration for an operator's own TeamCity instance. No TeamCity
server, project, credentials, or deployment is supplied by the source snapshot.

1. Configure the orchestrator with `TEAMCITY_ENABLED=true`, the operator's `TEAMCITY_URL`,
   `TEAMCITY_TOKEN`, and `TEAMCITY_BUILD_CONFIG_ID`. Store the token and the separate webhook
   Basic-auth credentials in an appropriate secret manager; do not commit them.
2. In the relevant TeamCity project, enable the webhook plugin and set its URL to
   `https://<your-orchestrator-host>/api/webhooks/teamcity`. Configure events for build start,
   finish, interruption, and removal from the queue, plus a bounded retry count.
3. Configure the webhook username and password to match the orchestrator's
   `ORCHESTRATOR_SERVICE_TEAMCITY_WEBHOOK_USER` and
   `ORCHESTRATOR_SERVICE_TEAMCITY_WEBHOOK_PASSWORD` settings. TeamCity sends these as
   a standard `Authorization: Basic` header; ensure any reverse proxy preserves it for this route.
4. Configure worker builds to pass their TeamCity build ID as `TEAMCITY_BUILD_ID`, which is used
   when claiming tasks and reporting worker status.
5. Test delivery and authentication against a non-production TeamCity project before enabling
   scheduling for real work.

See the [TeamCity webhook documentation](https://www.jetbrains.com/help/teamcity/teamcity-webhooks.html)
for the supported webhook configuration. The service also recognizes `BUILD_REMOVED_FROM_QUEUE`;
check that event's support against the webhook plugin version in use.
