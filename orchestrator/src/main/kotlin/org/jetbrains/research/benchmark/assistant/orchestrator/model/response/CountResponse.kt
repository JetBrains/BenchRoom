package org.jetbrains.research.benchmark.assistant.orchestrator.model.response

import kotlinx.serialization.Serializable

@Serializable
data class CountResponse(
    val count: Long,
)
