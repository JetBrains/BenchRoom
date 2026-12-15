package org.jetbrains.research.benchmark.assistant.common.model.request

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance

/**
 * Everything validating a task in [collectionId] (an id or a tag) produced, in one request, so the
 * orchestrator stores the task's status, strategy and results together or not at all. [task] is the
 * task as the worker validated it: its content is stored with the outcome, the clone URL validation
 * chose included, while its results always come from [outcome]. [batchId] is the batch the worker claimed
 * the task from; see [SaveStageResultsRequest] for why it is checked.
 */
@Serializable
data class RecordValidationOutcomeRequest(
    val collectionId: String,
    val batchId: String,
    val outcome: ExecutionValidationMemoryStatus,
    val task: TaskInstance? = null,
)
