package org.jetbrains.research.benchmark.assistant.common.model.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Fields displayed by task tables. Full task content is loaded through the existing task APIs. */
@Serializable
data class TaskInstanceSummary(
    @SerialName("instance_id") val instanceId: String,
    val repo: String,
    @SerialName("change_id") val changeId: String,
    @SerialName("is_commit") val isCommit: Boolean,
    val status: TaskStatus,
)
