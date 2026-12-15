package org.jetbrains.research.benchmark.assistant.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ProblemStatementGateConfig(
    val enabled: Boolean,
    @SerialName("model")
    val llmProviderId: String
)
