package org.jetbrains.research.benchmark.assistant.common.model.domain.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TaskGenerationConfig(
    @SerialName("fetch_version")
    val fetchVersion: Boolean
) {
    companion object
}
