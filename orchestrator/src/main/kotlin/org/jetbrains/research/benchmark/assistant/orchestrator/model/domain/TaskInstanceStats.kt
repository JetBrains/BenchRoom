package org.jetbrains.research.benchmark.assistant.orchestrator.model.domain

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class TaskInstanceStats(
    val pending: Long,
    val running: Long,
    val success: Long,
    val failed: Long,
    val projects: Long,
) {
    // Derived, but part of the API body; ALWAYS keeps it there even under an encoder that drops defaults.
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val total: Long = pending + running + success + failed
}
