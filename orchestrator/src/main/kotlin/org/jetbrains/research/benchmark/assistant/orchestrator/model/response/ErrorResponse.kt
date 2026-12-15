package org.jetbrains.research.benchmark.assistant.orchestrator.model.response

import kotlinx.serialization.Serializable

@Serializable
data class ErrorResponse(
    val error: String,
    val code: String? = null,
)
