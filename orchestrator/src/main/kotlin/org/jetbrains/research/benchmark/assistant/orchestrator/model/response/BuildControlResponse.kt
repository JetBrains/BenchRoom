package org.jetbrains.research.benchmark.assistant.orchestrator.model.response

import kotlinx.serialization.Serializable

@Serializable
data class StoppedBuildsResponse(val stopped: Int)

@Serializable
data class LaunchedBuildsResponse(val launchedBuildIds: List<String>)
