package org.jetbrains.research.benchmark.assistant.orchestrator.model.response

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.UserRole

@Serializable
data class MeResponse(
    val email: String,
    val role: UserRole,
)
