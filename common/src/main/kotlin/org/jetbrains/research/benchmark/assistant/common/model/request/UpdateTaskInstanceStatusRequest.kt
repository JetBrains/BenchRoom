package org.jetbrains.research.benchmark.assistant.common.model.request

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus

/**
 * [collectionId] (an id or a tag) scopes the transition: each collection holds its own copy of a task.
 * [batchId] is the batch the worker claimed the task from; see [SaveStageResultsRequest] for why it is checked.
 */
@Serializable
data class UpdateTaskInstanceStatusRequest(
    val collectionId: String,
    val batchId: String,
    val status: TaskStatus,
    val attempt: Int? = null,
)
