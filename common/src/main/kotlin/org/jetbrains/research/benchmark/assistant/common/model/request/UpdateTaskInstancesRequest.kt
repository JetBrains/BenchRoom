package org.jetbrains.research.benchmark.assistant.common.model.request

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance

/** [collectionId] (an id or a tag) is the collection whose copies of the tasks are updated. */
@Serializable
data class UpdateTaskInstancesRequest(
    val collectionId: String,
    val items: List<TaskInstance>,
)
