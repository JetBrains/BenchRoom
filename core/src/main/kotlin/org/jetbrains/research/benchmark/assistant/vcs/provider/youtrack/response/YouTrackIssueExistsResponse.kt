package org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack.response

import kotlinx.serialization.Serializable

@Serializable
internal data class YouTrackIssueExistsResponse(
    val id: String? = null,
)
