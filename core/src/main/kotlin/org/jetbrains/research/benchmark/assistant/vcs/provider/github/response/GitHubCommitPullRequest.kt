package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlinx.serialization.Serializable

@Serializable
internal data class GitHubCommitPullRequest(
    val number: Int
)
