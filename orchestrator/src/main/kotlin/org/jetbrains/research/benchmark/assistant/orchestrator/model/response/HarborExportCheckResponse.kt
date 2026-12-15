package org.jetbrains.research.benchmark.assistant.orchestrator.model.response

import kotlinx.serialization.Serializable

/** [unconvertible] are the accepted tasks the Harbor download leaves out. */
@Serializable
data class HarborExportCheckResponse(
    val unconvertible: List<UnconvertibleTask>,
)

@Serializable
data class UnconvertibleTask(
    val instanceId: String,
    val reason: String,
)
