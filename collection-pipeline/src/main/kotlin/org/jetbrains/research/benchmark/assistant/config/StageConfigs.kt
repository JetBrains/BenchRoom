package org.jetbrains.research.benchmark.assistant.config

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*

/** Shared settings needed before either stage is loaded. */
data class CommonConfig(
    val main: MainConfig,
    val params: RunParameters,
)

/**
 * Everything the search stages consume. The runtime analogue of the `SearchRunConfig` DTO,
 * without its persistence fields (id, name, timestamps) and with runtime types built.
 */
data class SearchStageConfig(
    val main: MainConfig,
    val params: RunParameters,
    val commitSearch: CommitSearchConfig,
    val prSearch: PRSearchConfig,
    val repoSearch: RepoSearchConfig,
    val taskGeneration: TaskGenerationConfig,
)

/**
 * Everything the execution-validation stages consume. The runtime analogue of the
 * `ValidationRunConfig` DTO, without its persistence fields.
 */
data class ValidationStageConfig(
    val main: MainConfig,
    val params: RunParameters,
    val executionValidation: ExecutionValidationConfig,
    val docker: DockerConfig,
)
