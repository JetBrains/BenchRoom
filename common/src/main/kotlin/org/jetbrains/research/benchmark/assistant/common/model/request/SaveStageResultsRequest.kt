package org.jetbrains.research.benchmark.assistant.common.model.request

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance

/**
 * [item] with what a validation stage found for it, in [collectionId] (an id or a tag). Once saved, the task waits for
 * the next stage.
 *
 * [batchId] is the batch the worker claimed the task from, and a worker's writes apply only while the task is RUNNING
 * in that batch. The task id alone is not enough: a task can be removed from the collection while a worker validates
 * it, and a later search can add it back with the same id. The new task joins a batch only when a later run starts,
 * and every run makes new batches, so the old worker's write no longer matches it.
 */
@Serializable
data class SaveStageResultsRequest(
    val collectionId: String,
    val batchId: String,
    val item: TaskInstance,
)
