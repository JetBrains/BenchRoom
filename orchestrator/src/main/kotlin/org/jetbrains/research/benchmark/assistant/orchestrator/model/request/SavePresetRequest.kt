package org.jetbrains.research.benchmark.assistant.orchestrator.model.request

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.PresetSections

@Serializable
data class SavePresetRequest(
    val name: String,
    val description: String? = null,
    val main: MainConfig,
    @SerialName("commit_search")
    val commitSearch: CommitSearchConfig.Search,
    @SerialName("pr_search")
    val prSearch: PRSearchConfig.Search,
    @SerialName("repo_search")
    val repoSearch: RepoSearchConfig.Search,
    @SerialName("task_generation")
    val taskGeneration: TaskGenerationConfig,
    @SerialName("execution_validation")
    val executionValidation: ExecutionValidationConfig,
    val docker: DockerConfig,
) {
    fun toPresetSections() = PresetSections(
        main = main,
        commitSearch = commitSearch,
        prSearch = prSearch,
        repoSearch = repoSearch,
        taskGeneration = taskGeneration,
        executionValidation = executionValidation,
        docker = docker,
    )
}
