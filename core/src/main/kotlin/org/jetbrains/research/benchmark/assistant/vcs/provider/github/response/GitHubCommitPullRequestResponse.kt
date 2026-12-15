package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class GitHubCommitPullRequestResponse(
    val number: Int,
    val state: String,
    @SerialName("html_url")
    val htmlUrl: String
)
