package org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*

/**
 * The preset-shaped sections a run is started with, stored as that run's own config. The run's
 * `RunConfig` is these sections plus the `RunParameters` recorded on the run (see `docs/orchestrator/config_presets_and_run_configs.md`).
 *
 * The variant matches the run type, and every section inside a variant is required — a request that lacks one is
 * rejected at deserialization instead of storing a config its run type cannot resolve.
 *
 * There is no name or description: a run config is not something anyone looks up or picks from a
 * list, so naming it would only invite confusion with the presets that do carry names.
 */
sealed interface RunPresetSections {
    val main: MainConfig
}

/** The sections a search run is started with; carries no validation sections. */
@Serializable
data class SearchPresetSections(
    override val main: MainConfig,
    @SerialName("commit_search")
    val commitSearch: CommitSearchConfig.Search,
    @SerialName("pr_search")
    val prSearch: PRSearchConfig.Search,
    @SerialName("repo_search")
    val repoSearch: RepoSearchConfig.Search,
    @SerialName("task_generation")
    val taskGeneration: TaskGenerationConfig,
) : RunPresetSections

/** The sections a validation run is started with; carries no search sections. */
@Serializable
data class ValidationPresetSections(
    override val main: MainConfig,
    @SerialName("execution_validation")
    val executionValidation: ExecutionValidationConfig,
    val docker: DockerConfig,
) : RunPresetSections
