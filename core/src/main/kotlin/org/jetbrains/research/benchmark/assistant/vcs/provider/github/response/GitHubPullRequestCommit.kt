package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlinx.serialization.Serializable

@Serializable
internal data class GitHubPullRequestCommit(
    val sha: String,
    val commit: Details,
    val parents: List<Parent>
) {
    @Serializable
    data class Details(
        val message: String,
        val committer: Signature,
        val author: Signature,
    )

    @Serializable
    data class Signature(
        val date: String
    )

    @Serializable
    data class Parent(
        val sha: String
    )
}
