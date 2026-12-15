package org.jetbrains.research.benchmark.assistant.common.model.domain.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/**
 * Which stages a run covers. [SEARCH_VALIDATE] runs both in one invocation, so its config carries
 * the union of the sections the other two carry.
 *
 * Only [SEARCH] and [VALIDATION] can be started through the API today; [SEARCH_VALIDATE] is
 * reachable from a local pipeline invocation. That is a gap in what the UI offers, not a rule —
 * the backend stores and reads back all three.
 */
@Serializable
enum class RunType { SEARCH, VALIDATION, SEARCH_VALIDATE }

/**
 * The configuration a single pipeline run consumes: the preset-shaped sections it was started with,
 * merged with its `PipelineRunParameters` (max tasks, parallelism, specific repos/PRs/commits), and
 * immutable afterwards. See `docs/orchestrator/config_presets_and_run_configs.md`.
 *
 * The variant matches the run's [RunType]: a run stores exactly the sections its own stages
 * need, and this is exactly what it gets back — no section is ever padded in from another
 * config. Serialized with a `type` discriminator (`search` / `validation` / `search_validate`).
 *
 * Match on [SearchConfigSections] / [ValidationConfigSections] rather than on the concrete variants when all
 * that matters is whether a stage's sections are present.
 */
@Serializable
sealed interface RunConfig {
    val id: String
    val name: String
    val description: String?
    val main: MainConfig
    val params: RunParameters
    val createdAt: Instant
    val updatedAt: Instant
}

/** The sections the search stage consumes, carried by [SearchRunConfig] and [SearchValidateRunConfig]. */
sealed interface SearchConfigSections {
    val commitSearch: CommitSearchConfig
    val prSearch: PRSearchConfig
    val repoSearch: RepoSearchConfig
    val taskGeneration: TaskGenerationConfig
}

/** The sections the validation stage consumes, carried by [ValidationRunConfig] and [SearchValidateRunConfig]. */
sealed interface ValidationConfigSections {
    val executionValidation: ExecutionValidationConfig
    val docker: DockerConfig
}

@Serializable
@SerialName("search")
data class SearchRunConfig(
    override val id: String,
    override val name: String,
    override val description: String?,
    override val main: MainConfig,
    override val params: RunParameters,
    override val commitSearch: CommitSearchConfig,
    override val prSearch: PRSearchConfig,
    override val repoSearch: RepoSearchConfig,
    override val taskGeneration: TaskGenerationConfig,
    override val createdAt: Instant,
    override val updatedAt: Instant,
) : RunConfig, SearchConfigSections

@Serializable
@SerialName("validation")
data class ValidationRunConfig(
    override val id: String,
    override val name: String,
    override val description: String?,
    override val main: MainConfig,
    override val params: RunParameters,
    override val executionValidation: ExecutionValidationConfig,
    override val docker: DockerConfig,
    override val createdAt: Instant,
    override val updatedAt: Instant,
) : RunConfig, ValidationConfigSections

@Serializable
@SerialName("search_validate")
data class SearchValidateRunConfig(
    override val id: String,
    override val name: String,
    override val description: String?,
    override val main: MainConfig,
    override val params: RunParameters,
    override val commitSearch: CommitSearchConfig,
    override val prSearch: PRSearchConfig,
    override val repoSearch: RepoSearchConfig,
    override val taskGeneration: TaskGenerationConfig,
    override val executionValidation: ExecutionValidationConfig,
    override val docker: DockerConfig,
    override val createdAt: Instant,
    override val updatedAt: Instant,
) : RunConfig, SearchConfigSections, ValidationConfigSections
