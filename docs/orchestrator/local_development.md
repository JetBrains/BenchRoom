# Orchestrator — Local Development Guide

This document records local configuration behavior for the source snapshot. It is not a
supported run guide: the repository is not expected to build or run as-is, and no deployment
instructions or infrastructure are supplied.

## Overview

The orchestrator is a self-contained Ktor (JVM 21) server backed by a SQL database. The
database driver is chosen from the JDBC URL, so locally you can run against either:

- **SQLite** — zero setup, a single file on disk. The quickest way to iterate; this is what
  the bundled *Run Orchestrator Service* IDE run config uses.
- **PostgreSQL** — closest to production, brought up alongside the server with Docker Compose.

Both drivers are bundled in the image, so switching is just a matter of the
`ORCHESTRATOR_DB_URL` you pass.

## 1. Configuration

Configuration is fully environment-driven via `OrchestratorConfig.fromEnvironment()`. Each
value can be supplied either as a real environment variable (e.g. in an IDE run config) or
through `core/src/main/resources/config/env.secret.properties` (the file the collection pipeline
reads its tokens from too), which is **gitignored** so secrets never get committed. The file is
read from the source tree at run time, from the repository root or a module directory; the build
excludes it from packaged resources, so it does not end up in a JAR.

| Variable                   | Required | Local default / example                 | Description                                                                                                     |
|----------------------------|----------|-----------------------------------------|-----------------------------------------------------------------------------------------------------------------|
| `ORCHESTRATOR_PORT`        | Yes      | `8080`                                  | HTTP server port                                                                                                |
| `ORCHESTRATOR_BASE_URL`    | Yes      | `http://localhost:8080`                 | Self-referencing base URL                                                                                       |
| `ORCHESTRATOR_DB_URL`      | Yes      | `jdbc:sqlite:./orchestrator.db`         | JDBC URL — `jdbc:sqlite:...` or `jdbc:postgresql:...`                                                           |
| `ORCHESTRATOR_DB_USER`     | For PostgreSQL | `orchestrator`                    | Database user; not needed for SQLite                                                                            |
| `ORCHESTRATOR_DB_PASSWORD` | For PostgreSQL | (operator-defined)                | Database password; not needed for SQLite                                                                        |
| `TEAMCITY_ENABLED`         | No       | `false`                                 | Set `true` to enable the optional TeamCity scheduler; otherwise the no-op scheduler makes no TeamCity calls |
| `TEAMCITY_URL`             | When enabled | (operator-supplied)                  | Base URL of the operator's TeamCity server                                                 |
| `TEAMCITY_TOKEN`           | When enabled | (operator-supplied)                  | TeamCity API token                                                                          |
| `TEAMCITY_BUILD_BRANCH`    | No       | (build configuration default)           | Optional branch for the triggered worker build                                               |
| `TEAMCITY_BUILD_CONFIG_ID` | When enabled | (operator-supplied)                  | TeamCity build configuration to trigger                                                     |
| `ORCHESTRATOR_SERVICE_TEAMCITY_WEBHOOK_USER` / `ORCHESTRATOR_SERVICE_TEAMCITY_WEBHOOK_PASSWORD` | No | (unset) | Optional Basic-auth credentials accepted for TeamCity webhook callbacks; see [TeamCity build tracking](teamcity_build_tracking.md) |
| `AUTH_ENABLED`             | No       | `false`                                 | Verify Google access tokens or configured Basic credentials on `/api` requests; disabled mode is for local development only |
| `DEV_USER_EMAIL`           | No       | `dev@localhost`                         | Identity attributed to requests when `AUTH_ENABLED=false`                                                       |
| `TOKEN_CHECK_ENABLED`      | No       | `false`                                 | Check the configured model token before a run starts                                           |

Pipeline workers use operator-provided credentials for the selected integrations. The
orchestrator can read these optional local fallbacks when a request does not supply a value:

| Variable              | Required | Description                                                  |
|-----------------------|----------|--------------------------------------------------------------|
| `GITHUB_TOKEN`        | No       | GitHub PAT used when a request omits its own.                |
| `LITELLM_API_KEY`     | No       | LiteLLM-compatible service key used when a request omits its own. |
| `LITELLM_BASE_URL`    | No       | Operator-configured LiteLLM-compatible service endpoint.           |
| `YOUTRACK_TOKEN`      | No       | YouTrack permanent token.                                    |

Each fallback is resolved on its own and is not tied to a destination. A request that supplies
only a LiteLLM base URL is served with the fallback `LITELLM_API_KEY` at that URL, and the
fallback `YOUTRACK_TOKEN` is used with whichever YouTrack URL the run's preset names. Configure
fallback values only on an instance where every caller is trusted; with `AUTH_ENABLED=false`
that is everyone who can reach the port.

An ignored `core/src/main/resources/config/env.secret.properties` file may hold local values.
Use placeholders in documentation and never commit real credentials. For example:

```properties
ORCHESTRATOR_BASE_URL=http://localhost:8080
LITELLM_BASE_URL=<your-service-endpoint>
LITELLM_API_KEY=<your-service-key>
GITHUB_TOKEN=<your-github-token>
YOUTRACK_TOKEN=<your-youtrack-token>
```

When `TEAMCITY_ENABLED` is unset or `false`, the service uses a no-op scheduler; this does not
start workers. Do not expose a service with `AUTH_ENABLED=false` to an untrusted network.

## Source-only status

No launch or Docker Compose procedure is supported for this snapshot. The application code has
local SQLite and PostgreSQL configuration paths, and an operator may configure TeamCity and
authentication separately when rebuilding it. The no-op scheduler does not start local workers;
do not expose the auth-disabled development mode to an untrusted network. The Compose file
requires an operator-provided database password, treats the local secret properties as optional,
and publishes its ports on the loopback interface only; its image build and runtime have not
been verified for this snapshot.

