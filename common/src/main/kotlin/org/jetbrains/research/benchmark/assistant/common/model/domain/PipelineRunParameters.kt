package org.jetbrains.research.benchmark.assistant.common.model.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Per-run inputs that are not part of a preset. Merged with the sections the run was started with,
 * they make up the run's `RunConfig`.
 */
@Serializable
data class PipelineRunParameters(
    val presetName: String,
    val searchParameters: SearchParameters?,
    val validationParameters: ValidationParameters?,
    val specificCommitHashes: List<String> = emptyList(),
    val specificPrNumbers: List<Int> = emptyList(),
    val specificRepoIdentifiers: List<String> = emptyList(),
    /**
     * Whether validation takes over the results of tasks already accepted under the same strategy
     * instead of validating them again. Off, every pending task is validated from scratch.
     */
    val reuseExistingTasks: Boolean = true,
)

@Serializable
data class SearchParameters(
    val maxTasksToFind: Int,
)

@Serializable
data class ValidationParameters(
    val maxTasksToValidate: Int?,
    val maxParallelTeamCityBuilds: Int?,
    /**
     * The tasks a run being started was asked to validate, when the caller chose them; null when it takes the first
     * pending ones. Not stored with the run: restarting a batch takes the batch's own tasks.
     */
    @Transient
    val chosenTaskInstanceIds: List<String>? = null,
)
