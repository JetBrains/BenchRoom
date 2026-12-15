# Collection pipeline configuration

This is a brief reference to the retained configuration shape. The current repository snapshot is for source review only; it is not a supported runnable release, and some model configuration references remain unresolved.

## Configuration files and run modes

Pipeline presets are JSON files under `collection-pipeline/src/main/resources/config/`:

- `main.json`: dataset format, VCS, issue provider, change type, and age cutoff.
- `run.json`: per-run dataset paths, limits, and optional repository/PR/commit targets.
- `reposearch.json`, `prsearch.json`, and `commitsearch.json`: discovery and filtering.
- `taskgeneration.json`: task generation options.
- `executionvalidation.json`: validation strategy, image saving, and cache housekeeping.
- `docker.json`: container image, mounts, and repository access settings.

In local mode, the pipeline reads the config directory passed to it. With `--run-id`, it obtains the run configuration from the orchestrator instead.

## `main.json`

The current default uses GitHub:

```json
{
  "dataset_type": "json",
  "vcs": "github",
  "issue_system": "github",
  "code_change_type": "pr",
  "code_change_cutoff_months": 24
}
```

Supported VCS in this snapshot: `github`. Supported issue providers: `github`, `youtrack`, and `jira`.

- `issue_system` may be a provider string, such as `"github"`, or an object containing `provider` and `url`.
- A YouTrack configuration must provide its own instance URL, for example `{"provider":"youtrack","url":"https://youtrack.example"}`. Supply `YOUTRACK_TOKEN` separately when the instance requires authentication.
- Jira may specify an instance URL; when omitted, the current default points to the public Apache Jira instance. `JIRA_TOKEN` is optional and is needed only for Jira instances that require authentication.
- Every run requires an operator-configured LiteLLM-compatible service endpoint (`LITELLM_BASE_URL`), API key (`LITELLM_API_KEY`), and suitable model identifier. This snapshot does not select or validate a model identifier.
- `code_change_type` is `pr` or `commit`; `code_change_cutoff_months` limits the age of searched changes.

Secret values may be supplied through environment variables or a local `env.secret.properties` file. The tracked `env.secret.example.properties` contains placeholders only; do not commit real credentials.

## `run.json`

`run.json` contains per-run settings such as `dataset_path`, `max_tasks_to_find`, `max_tasks_to_validate`, `specific_repo_identifiers`, `specific_pr_numbers`, and `specific_commit_hashes`. A non-empty specific-target list replaces the filters for that search category. Dataset paths and artifact management are local-run concerns; an orchestrated run stores its run/task state through the service.

## Search and task generation

Search and task-generation sections contain the filters and options used by the selected VCS and issue provider. Filter configuration types and defaults are defined in the `common` and `collection-pipeline` source. The UI presents GitHub filters; model IDs are operator-supplied and are not validated here.

## Execution validation and image saving

`executionvalidation.json` selects the validation strategy and image-saving behavior. Image saving methods are `NONE`, `COMMIT`, `PUSH`, and `COMMIT_AND_PUSH`; the default is `NONE`. Registry authentication in this snapshot retains Google Artifact Registry (`gar`) support. A registry and repository path must be supplied by the operator before enabling a push; no organization registry is configured.

The execution validator requires Docker. `docker.json` selects the base image and may configure mounts, environment passthrough, Git credentials, and whether the repository is already present in the image. Treat generated images and artifacts as potentially containing repository data; review their contents and rights before sharing.

Cache housekeeping is optional. Its targets can describe Docker volumes, host paths, or Docker image/build-cache data, with optional size limits and cleanup scripts. Review any cleanup script's scope before enabling it; do not run it against data you do not own.

## Source-only status

This guide describes configuration shapes but does not claim that the current snapshot builds or runs. A runnable release still needs supported model identifiers, provider setup, dependency/build validation, and tested local execution instructions.