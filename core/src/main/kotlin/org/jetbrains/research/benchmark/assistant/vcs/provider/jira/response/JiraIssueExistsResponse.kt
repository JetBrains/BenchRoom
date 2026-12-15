package org.jetbrains.research.benchmark.assistant.vcs.provider.jira.response

import kotlinx.serialization.Serializable

@Serializable
internal data class JiraIssueExistsResponse(
    val key: String? = null,
)
