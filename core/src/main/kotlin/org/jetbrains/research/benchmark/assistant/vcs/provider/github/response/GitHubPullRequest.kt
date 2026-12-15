package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Represents a pull request from the GitHub REST API.
 * This class is designed to match the structure of the REST API response.
 */

@Serializable
internal data class GitHubPullRequest(
    val url: String,
    val id: Long,
    @SerialName("node_id") val nodeId: String,
    @SerialName("html_url") val htmlUrl: String,
    @SerialName("diff_url") val diffUrl: String,
    @SerialName("patch_url") val patchUrl: String,
    @SerialName("issue_url") val issueUrl: String,
    val number: Int,
    val state: String,
    val locked: Boolean,
    val title: String,
    val user: User,
    val body: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("closed_at") val closedAt: String? = null,
    @SerialName("merged_at") val mergedAt: String? = null,
    @SerialName("merge_commit_sha") val mergeCommitSha: String? = null,
    val assignee: User? = null,
    val assignees: List<User> = emptyList(),
    @SerialName("requested_reviewers") val requestedReviewers: List<User> = emptyList(),
    @SerialName("requested_teams") val requestedTeams: List<Team> = emptyList(),
    val labels: List<Label> = emptyList(),
    val draft: Boolean = false,
    @SerialName("commits_url") val commitsUrl: String,
    @SerialName("review_comments_url") val reviewCommentsUrl: String,
    @SerialName("review_comment_url") val reviewCommentUrl: String,
    @SerialName("comments_url") val commentsUrl: String,
    @SerialName("statuses_url") val statusesUrl: String,
    val head: Branch,
    val base: Branch,
    @SerialName("author_association") val authorAssociation: String,
    @SerialName("active_lock_reason") val activeLockReason: String? = null
) {
    @Serializable
    data class User(
        val login: String,
        val id: Long,
        @SerialName("node_id") val nodeId: String,
        @SerialName("avatar_url") val avatarUrl: String,
        @SerialName("gravatar_id") val gravatarId: String,
        val url: String,
        @SerialName("html_url") val htmlUrl: String,
        @SerialName("followers_url") val followersUrl: String,
        @SerialName("following_url") val followingUrl: String,
        @SerialName("gists_url") val gistsUrl: String,
        @SerialName("starred_url") val starredUrl: String,
        @SerialName("subscriptions_url") val subscriptionsUrl: String,
        @SerialName("organizations_url") val organizationsUrl: String,
        @SerialName("repos_url") val reposUrl: String,
        @SerialName("events_url") val eventsUrl: String,
        @SerialName("received_events_url") val receivedEventsUrl: String,
        val type: String,
        @SerialName("site_admin") val siteAdmin: Boolean
    )

    @Serializable
    data class Team(
        val id: Long,
        val name: String
    )

    @Serializable
    data class Label(
        val id: Long,
        @SerialName("node_id") val nodeId: String,
        val url: String,
        val name: String,
        val color: String,
        val default: Boolean,
        val description: String? = null
    )

    @Serializable
    data class Branch(
        val label: String? = null,
        val ref: String? = null,
        val sha: String? = null,
        val user: User? = null
    )
}
