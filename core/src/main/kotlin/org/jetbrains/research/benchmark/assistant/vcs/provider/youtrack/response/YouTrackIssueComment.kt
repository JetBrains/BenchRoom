package org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack.response

import kotlinx.serialization.Serializable

@Serializable
internal data class YouTrackIssueComment(
    val text: String,
    val created: Long,
    val updated: Long? = null
)
