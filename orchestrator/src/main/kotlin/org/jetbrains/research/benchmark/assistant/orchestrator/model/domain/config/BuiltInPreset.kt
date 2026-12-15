package org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*

/**
 * A preset built from the pipeline's preset files instead of the database: `default`, or one for a repository type
 * whose settings the preset editor cannot set. The UI fills a new [Preset] from it, so its sections
 * serialize under the same keys as a [Preset]'s.
 */
@Serializable
data class BuiltInPreset(
    val name: String,
    val description: String,
    val main: MainConfig,
    val commitSearch: CommitSearchConfig,
    val prSearch: PRSearchConfig,
    val repoSearch: RepoSearchConfig,
    val taskGeneration: TaskGenerationConfig,
    val executionValidation: ExecutionValidationConfig,
    val docker: DockerConfig,
    /**
     * The repositories a search from it looks in, from the `specific_repo_identifiers` of its run.json. A stored
     * preset never holds a target, so this is served next to the sections, for the run dialog to fill in.
     */
    val specificRepoIdentifiers: List<String>,
)
