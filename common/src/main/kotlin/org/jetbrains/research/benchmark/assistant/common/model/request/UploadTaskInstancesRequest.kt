package org.jetbrains.research.benchmark.assistant.common.model.request

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance

/** A task the collection already holds is kept as it is; removing it first is how it gets collected again. */
@Serializable
data class UploadTaskInstancesRequest(
    val collectionId: String,
    val items: List<TaskInstance>,
    /** The search run that found [items]; null for uploads that do not come from a search run. */
    val searchRunId: String? = null,
)
