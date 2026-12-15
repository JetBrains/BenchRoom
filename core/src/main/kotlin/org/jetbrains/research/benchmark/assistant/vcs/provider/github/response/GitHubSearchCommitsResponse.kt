package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class GitHubSearchCommitsResponse(
    @SerialName("total_count")
    val totalCount: Int,
    @SerialName("incomplete_results")
    val incompleteResults: Boolean,
    val items: List<Item>
) {
    @Serializable
    data class Item(
        val url: String,
        val sha: String,
        @SerialName("node_id")
        val nodeId: String,
        @SerialName("html_url")
        val htmlUrl: String,
        @SerialName("comments_url")
        val commentsUrl: String,
        val commit: CommitDetails,
        val author: User? = null,
        val committer: User? = null,
        val parents: List<CommitParent> = emptyList(),
        val repository: RepositorySummary,
        val score: Double
    )

    @Serializable
    data class CommitDetails(
        val url: String,
        val author: CommitAuthor,
        val committer: CommitAuthor,
        val message: String,
        val tree: CommitTree,
        @SerialName("comment_count")
        val commentCount: Int
    )

    @Serializable
    data class CommitAuthor(
        val name: String,
        val email: String,
        val date: String
    )

    @Serializable
    data class CommitTree(
        val url: String,
        val sha: String
    )

    @Serializable
    data class CommitParent(
        val url: String,
        @SerialName("html_url")
        val htmlUrl: String,
        val sha: String
    )

    @Serializable
    data class User(
        val login: String,
        val id: Long,
        @SerialName("node_id")
        val nodeId: String,
        @SerialName("avatar_url")
        val avatarUrl: String,
        @SerialName("html_url")
        val htmlUrl: String,
        val type: String,
        @SerialName("site_admin")
        val siteAdmin: Boolean
    )

    @Serializable
    data class RepositorySummary(
        val id: Long,
        @SerialName("node_id")
        val nodeId: String,
        val name: String,
        @SerialName("full_name")
        val fullName: String,
        val private: Boolean,
        val owner: User,
        @SerialName("html_url")
        val htmlUrl: String,
        val description: String? = null,
        val fork: Boolean
    )
}
