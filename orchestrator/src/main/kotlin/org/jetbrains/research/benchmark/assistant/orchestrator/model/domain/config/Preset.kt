package org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import kotlin.time.Instant

/**
 * A reusable configuration template managed through the UI. Unlike [RunConfig] (the fully-resolved
 * configuration a running pipeline consumes), a preset carries only the sections that are shared
 * across runs; the per-run knobs (max tasks to find/validate, parallelism, specific repos/PRs/
 * commits) are supplied when a run is started and live with the run, not the preset.
 */
@Serializable
data class Preset(
    val id: String,
    val name: String,
    val description: String?,
    val main: MainConfig,
    val commitSearch: CommitSearchConfig,
    val prSearch: PRSearchConfig,
    val repoSearch: RepoSearchConfig,
    val taskGeneration: TaskGenerationConfig,
    val executionValidation: ExecutionValidationConfig,
    val docker: DockerConfig,
    val ownerEmail: String,
    val createdAt: Instant,
    val updatedAt: Instant,
)
