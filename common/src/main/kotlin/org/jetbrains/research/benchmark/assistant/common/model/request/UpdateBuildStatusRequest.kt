package org.jetbrains.research.benchmark.assistant.common.model.request

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState

@Serializable
data class UpdateBuildStatusRequest(
    val status: BuildState,
    val errorMessage: String? = null,
)
