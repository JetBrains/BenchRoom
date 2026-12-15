package org.jetbrains.research.benchmark.assistant.orchestrator.model.response

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.StartedRun

/**
 * Result returned by startSearch and startValidation endpoints.
 */
@Serializable
data class StartRunResponse(
    val pipelineRunId: String,
    val collectionId: String,
    val launchedBuildIds: List<String>,
    val batchIds: List<String> = emptyList(),
    val failedBuildConfigIds: List<String> = emptyList(),
    val message: String? = null,
)

fun StartedRun.toResponse(): StartRunResponse {
    val batchCount = batchIds.size + failedBatchIds.size
    val buildMessage = if (failedBatchIds.isNotEmpty()) "${failedBatchIds.size} out of $batchCount builds failed to launch" else null
    return StartRunResponse(
        pipelineRunId = pipelineRunId,
        collectionId = collectionId,
        launchedBuildIds = launchedBuildIds,
        batchIds = batchIds,
        failedBuildConfigIds = failedBatchIds,
        message = listOfNotNull(reuseMessage, skipMessage, buildMessage).joinToString("; ").ifEmpty { null },
    )
}
