package org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*

/**
 * Everything a preset stores apart from its name and description. A run's config is made from
 * these sections plus the run's own parameters.
 */
data class PresetSections(
    val main: MainConfig,
    val commitSearch: CommitSearchConfig.Search,
    val prSearch: PRSearchConfig.Search,
    val repoSearch: RepoSearchConfig.Search,
    val taskGeneration: TaskGenerationConfig,
    val executionValidation: ExecutionValidationConfig,
    val docker: DockerConfig,
)
