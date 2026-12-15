package org.jetbrains.research.benchmark.assistant.orchestrator.model.request

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.PipelineRunParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunEnvParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.ValidationTasks
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.ValidationPresetSections

@Serializable
data class StartValidationRunRequest(
    val collectionId: String,
    val presetName: String,
    override val config: ValidationPresetSections? = null,
    val tasks: ValidationTasks = ValidationTasks.FirstPending(),
    /**
     * Left out, the orchestrator picks it from the task count — a caller that only knows how
     * many tasks it wants validated does not have to work out how they have to be split.
     */
    val maxParallelTeamCityBuilds: Int? = null,
    val envParameters: RunEnvParameters? = null,
    val smokeMode: Boolean = false,
    val reuseExistingTasks: Boolean = true,
) : StartRunRequest {
    override fun toPipelineRunParameters() = PipelineRunParameters(
        presetName = presetName,
        searchParameters = null,
        validationParameters = tasks.toValidationParameters(maxParallelTeamCityBuilds),
        specificCommitHashes = emptyList(),
        specificPrNumbers = emptyList(),
        specificRepoIdentifiers = emptyList(),
        reuseExistingTasks = reuseExistingTasks,
    )
}
