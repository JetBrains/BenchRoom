# Orchestrator — Configs, Presets, and Run Configs

A config in the orchestrator plays two roles that pull in opposite directions:

- as something **you edit** — a named bundle of settings you tweak, rename, and throw away;
- as something **a run reads** — the exact settings a launched pipeline consumes, which must never
  change after the fact, because they are the only record of *how* a collection was produced.

Trying to serve both roles with one mutable row is what the current design deliberately avoids.
This document explains what we settled on and why.

## The model

Every config lives in the same `configs` table (plus its section tables: `main_configs`,
`config_filters`, `docker_configs`, and so on). A boolean column, `is_preset`, splits them into
two kinds:

| Kind           | `is_preset` | Who points at it            | Mutable?                       |
|----------------|-------------|-----------------------------|--------------------------------|
| **Preset**     | `true`      | nobody                      | yes: edit, rename, hard-delete |
| **Run config** | `false`     | exactly one pipeline run    | no: refused by the API         |

A **preset** is the reusable, user-facing thing: it is what `/api/presets` lists, what you create
and edit in the UI, and what the run dialog loads its initial values from.

A **built-in preset** is not stored: `/api/presets/built-in` builds it from its preset files under
`orchestrator/src/main/resources/presets/<name>/`. The current source snapshot includes a `default`
preset. A file it lacks is loaded from `default/`, as in the pipeline. These files are kept apart
from the pipeline defaults so that changes to local pipeline configuration do not silently change
the preset offered by the web UI. The UI has no settings of its own: a new preset starts from the
built-in preset, and the run dialog starts from the stored preset named `default`, or from the
built-in `default` when there is none.

A **run config** is what a run actually executes against. It is created when the run starts, from
the settings sent with the start-run request, and nothing can change it afterwards. It has no
description, and its name is not its own: it is the name of the preset its settings came from,
which records provenance. Nobody looks a run config up by that name or picks one from a list.

### Where a run's settings come from

The frontend loads the settings of the config you picked into the start-run dialog and posts them
**in full** with the request. The orchestrator stores exactly what it was sent:

```
   preset "default" ──loaded into──▶ start-run dialog ──sent inline──▶ POST /api/runs/search
   (edit freely)                                                              │
                                                                              ▼
                                                          configs row, is_preset = false
                                                                              ▲
                                                          pipeline_runs.config_id ─┘
```

The preset is never referenced *for its sections* — only read from, at the moment the dialog was filled
in. Its name does come along, as the request's `presetName`, and is stored as the run config's own
name; that is what `PipelineRunParameters.presetName` reports. It records where a run's sections
came from, says nothing about whether they were edited on the way, and renaming or deleting the
preset afterwards leaves it untouched.

`presetName` is always required. When the request carries no `config` object, it also selects the
sections: the preset of that name is copied into the run's config. If no such preset exists and no
sections were sent, the request is rejected rather than configured from something the caller never
asked for.

"Exactly what it was sent" holds in both directions. Request bodies are decoded strictly (`apiJson`
in `Plugins.kt`), so a key the model does not declare fails the request with a 400 naming it,
instead of being dropped while the rest is stored. Settings that cannot do their job are refused
too: a filter switched on but left unconfigured, such as a dependency filter with no dependencies,
fails a preset save and an inline start-run request (`inertFilters`, mirrored by the frontend's
`filterConfigError`). A preset save also refuses switched-on cache housekeeping that does not fit the preset, such as a
target on a volume the preset does not mount (`CacheHousekeepingConfig.problems`); its cleanup scripts and host paths are
checked by the pipeline where it runs. A run started from a preset by name is not re-checked.

### A run stores only the sections its type needs and reads back exactly those

Every run has an explicit type (`pipeline_runs.run_type`: `SEARCH`, `VALIDATION` or
`SEARCH_VALIDATE`). A search run is started with search settings; a validation run with validation
settings; a search-validate run covers both stages in one invocation and carries the union.
Whichever sections a run type doesn't use simply get no rows:

| Section                  | Search run | Validation run | Search-validate run |
|--------------------------|------------|----------------|---------------------|
| `main`                   | ✓          | ✓              | ✓                   |
| `commit/pr/repo_search`  | ✓          | —              | ✓                   |
| `task_generation`        | ✓          | —              | ✓                   |
| `execution_validation`   | —          | ✓              | ✓                   |
| `docker`                 | —          | ✓              | ✓                   |

What is stored is what comes back: `GET /api/runs/{runId}/config` returns a **typed**
config: the sealed `RunConfig` (`SearchRunConfig` / `ValidationRunConfig` /
`SearchValidateRunConfig`, discriminated by a `type` field in the JSON) carrying exactly the
sections the run was started with. Nothing is ever padded in from another config. Every variant
also carries a `params` section with the run's own parameters, read from `pipeline_runs` rather than
stored with the config (see [below](#run-scalar-settings-do-not-belong-in-a-config)). Inside each
variant every section is non-null, so the stages keep compile-time guarantees. The pipeline loads
per stage: `ConfigLoader.loadCommon()` for the wiring every invocation needs, then `loadSearch()` /
`loadValidation()` from the branch that actually runs that stage. Those two match on the
`SearchConfigSections` / `ValidationConfigSections` marker interfaces rather than on the concrete variants, so
a search-validate run satisfies both. Loading a stage the run does not carry fails with a clear
error. A local run (which may execute both phases in one process) can load both from its config
directory.

`SEARCH_VALIDATE` has no start-run endpoint yet, so today it is reachable only from a local
pipeline invocation (`--run-type search_validate`, which is also the default when `--run-type` is
omitted). That is a gap in what is exposed, not a restriction: the column, the model and the
read path all accept it, so surfacing it later needs no schema change.

## Why

### Editing a config must not rewrite history

Before this design, a run referenced a shared config row directly. Editing that config after
launching a collection produced two bugs at once: the edit did **not** retroactively apply to work
already done, yet viewing the old run showed the *current* settings. The displayed config was
simply wrong about how the collection had been produced, and there was no way to recover the real
one. Storing what the run was started with makes a run's view of its config permanently accurate.

### Presets must be freely deletable

The non-nullable foreign key from runs to `configs` meant a config could never be removed while any
historical run referenced it. The previous workaround was a soft delete (`deleted_at`, plus a
partial unique index so a name could be reused): rows stayed forever, merely hidden from listings,
and every query had to remember to filter them out.

Per-run configs remove the need for that. Presets have no permanent referrers, so
`DELETE FROM configs` is safe and the soft-delete column is gone. Deleting a preset leaves every
past run fully resolvable through its own config.

### Run-scalar settings do not belong in a config

Values that describe *this launch* rather than *this configuration* — `maxTasksToFind`,
`maxTasksToValidate`, the scheduler's parallel-build limit, and the specific repos/PRs/commits — live on
`pipeline_runs`, never in a config. `MainConfig` and `ExecutionValidationConfig` hold only reusable
settings, and the same types serve presets, start-run settings, run configs and local config files,
so there is no preset-only variant to keep in step.

The pipeline still needs the per-run values, so `RunConfig` carries them in its separate
`params: RunParameters` section. `ConfigRepository.findByPipelineRunId` builds it from the run's
columns each time the config is read; it never becomes config rows. Two of its values are filled
in by the orchestrator rather than the request: `dataset_path` is the fixed
`ConfigRepository.RUN_DATASET_PATH`, since an orchestrated run writes its tasks back to the
orchestrator, and a run with no validation cap reads back `Int.MAX_VALUE`, i.e. validate every
pending task. `maxParallelTeamCityBuilds` is not in `params` at all: it is the orchestrator's own
scheduling setting, and the pipeline never sees it.

Stored search sections hold filters only. A run's specific targets replace the matching section's
filters when its config is read: non-empty `specificRepoIdentifiers` turn `repoSearch` into
`SpecificRepositories`, and likewise for PRs and commits. A preset therefore never carries a
one-off target.

A local config directory follows the same split. `run.json` supplies `RunParameters`, including
the `specific_*` targets, which replace the filters the same way (`narrowedTo`); every other file
holds exactly what a preset holds, so `scripts/upload-preset.main.kts` posts them unchanged.
`loadCommon()` returns `main` and `params` for the wiring every invocation needs, and `loadSearch()` /
`loadValidation()` add the stage's own sections. A file missing from the directory falls back to
the same file in `default/` under the nearest ancestor named `config`; a directory outside any
`config` directory has no fallback, so it must carry every file, `run.json` included. The files
themselves are described in [collection-pipeline-config.md](../collection-pipeline-config.md).

### Collections do not own a config

A collection is a bucket of tasks, not a configuration. Two runs in one collection can legitimately
be configured differently, and a validation run's config holds none of the search settings the
collection was built with, so pinning one config to the collection would always be telling a
partial truth. "What was this collection last doing?" is answered by looking at its most recent
run.

Quality-gate settings are deliberately not part of this at all: nothing in a pipeline run reads
them. The gates run from `QualityCheck.kt` (the standalone `:collection-pipeline:qualityCheck`
task), which loads `quality.json` from a local config directory, so the orchestrator neither stores
nor forwards them.

## Consequences to keep in mind

- **Run configs are not editable or deletable.** `OrchestratorService.updatePreset` and
  `deletePreset` resolve the id through `findPresetById()`, which never matches a run config, so it
  is answered as not found; `ConfigRepository.updatePreset` / `deletePreset` refuse it at the
  repository level too.
- **Preset lookups only see presets.** `findAllPresets()`, `findPresetByName()` and
  `findPresetById()` filter on `is_preset`; a run loads its own config through
  `findByPipelineRunId()` instead.
- **Names are unique per owner, among presets only.** `configs_owner_name_uniq` is a partial index
  on `(owner_id, name)` `WHERE is_preset`, so a run config can carry its preset's name, and two
  owners can each have a preset of the same name (`findPresetByName()` prefers the caller's own).
- **A run's preset name is copied at launch.** `PipelineRunParameters.presetName` reads
  `configs.name`, which `createRunConfig` / `copyIntoRunConfig` fill in from the request's
  `presetName` or the copied preset. It is a record of provenance, not a live link.
- **Stored filters are read leniently.** Each filter is its own `config_filters` row
  (`<section>.<filter>` plus its JSON), read back by `SearchFilterSerializer`, which ignores keys
  the model does not declare and falls back to defaults for missing ones. A row written under an
  old key name therefore reads back as that field's default, and fails only if the field has none.
  Renaming a filter field needs a data migration that rewrites the stored rows, or presets silently
  lose that setting; for the dependency filters the default empty list means "accept every
  repository".
- **The `configs` table grows with every run.** That is the accepted cost of an immutable audit
  trail; the rows are small, and nothing prunes them today.
- **Migrations.** Schema changes are represented by versioned migration files under
  [`orchestrator/src/main/resources/db/migration`](../../orchestrator/src/main/resources/db/migration).
  The source snapshot does not promise compatibility with databases created by earlier deployments.
  Review migration behavior and back up data before using the service with an existing database.

## Where this lives in the code

| Concern                                      | Location                                                                     |
|----------------------------------------------|------------------------------------------------------------------------------|
| `RunType`, sealed `RunConfig` variants       | `common/.../common/model/domain/config/RunConfig.kt`                         |
| Per-run parameters, target narrowing         | `common/.../common/model/domain/config/RunParameters.kt`                     |
| Filters that are on but cannot do their job  | `common/.../common/model/domain/config/InertFilters.kt`                      |
| `is_preset`, `pipeline_runs.config_id`       | `orchestrator/.../persistence/table/ConfigTables.kt`, `PipelineRunTables.kt` |
| Creating/copying run configs, preset queries | `orchestrator/.../persistence/repository/ConfigRepository.kt`                |
| Storing and reading filters                  | `orchestrator/.../persistence/SearchFilterSerializer.kt`                     |
| Strict request decoding                      | `orchestrator/.../api/Plugins.kt`                                            |
| Settings accepted on a start-run request     | `orchestrator/.../model/domain/config/RunPresetSections.kt`                  |
| Resolving a run's config, API-level guards   | `orchestrator/.../service/OrchestratorService.kt`                            |
| Loading a preset into the run dialog         | `frontend/src/components/NewRunDialog.tsx`                                   |
| Local and remote config loading              | `collection-pipeline/.../config/ConfigLoader.kt`                             |
| Per-stage runtime configs in the pipeline    | `collection-pipeline/.../config/StageConfigs.kt`                             |
