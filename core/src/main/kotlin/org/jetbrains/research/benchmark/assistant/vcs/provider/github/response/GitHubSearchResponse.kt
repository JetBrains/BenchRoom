package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlinx.serialization.Serializable

@Serializable
internal data class GitHubSearchResponse(
    val data: Data
) {
    @Serializable
    data class Data(
        val search: Result
    )

    @Serializable
    data class Result(
        val pageInfo: GitHubPageInfo,
        val repositoryCount: Int,
        val nodes: List<GitHubRepository>
    )
}
