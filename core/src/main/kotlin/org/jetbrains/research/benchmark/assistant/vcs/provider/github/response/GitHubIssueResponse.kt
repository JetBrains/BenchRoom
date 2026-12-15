package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
internal data class GitHubIssueResponse(
    val number: Int,
    val title: String,
    val body: String,
    val user: User,
    val state: String,
    val labels: List<Label>,
    val comments: Int,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("pull_request") val pullRequest: PullRequestRef? = null,

    // This will not be included in serialization.
    // We will collect it in another call to GitHub APIs, if needed
    @Transient
    var commentsList: List<GitHubComment>? = null
) {
    // The pullRequest attribute is only present if the object is actually a pull request. GitHub can be a bit weird.
    fun isIssue(): Boolean = pullRequest == null

    @Serializable
    data class PullRequestRef(
        val url: String? = null,
        @SerialName("html_url") val htmlUrl: String? = null,
        @SerialName("diff_url") val diffUrl: String? = null,
        @SerialName("patch_url") val patchUrl: String? = null
    )

    @Serializable
    data class User(
        val login: String
    )

    @Serializable
    data class Label(
        val name: String
    )
}
