package org.jetbrains.research.benchmark.assistant.orchestrator.model.request

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunEnvParameters

/** Body of the restart and resume routes: the credentials the new builds go out with. */
@Serializable
data class BuildControlRequest(
    val envParameters: RunEnvParameters? = null,
)
