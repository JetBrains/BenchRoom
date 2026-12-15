package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequestExtended

@Serializable
internal data class GitHubPullRequestContextResponse(
    val data: Data
) {
    val repository: Repository
        get() = data.repository

    @Serializable
    data class Data(
        val repository: Repository
    )

    @Serializable
    data class Repository(
        @SerialName("pullRequest")
        val pullRequest: PullRequest,
    )

    @Serializable
    data class PullRequest(
        val number: Int,
        val title: String,
        @SerialName("bodyText")
        val body: String,
        val createdAt: String,
        val baseRefOid: String,
        @SerialName("closingIssuesReferences")
        val closingIssues: IssueConnection,
        val commits: CountConnection,
        val mergeCommit: MergeCommit?,
    )

    /* ---------- sub-objects ---------- */

    @Serializable
    data class IssueConnection(
        val nodes: List<IssueNode>
    )

    @Serializable
    data class IssueNode(
        val number: Int
    )

    @Serializable
    data class CountConnection(
        val totalCount: Int
    )

    @Serializable
    data class MergeCommit(
        val oid: String,
        val message: String,
        val authoredDate: String,
        val parents: ParentConnection,
    )

    @Serializable
    data class ParentConnection(
        val totalCount: Int,
        val nodes: List<ParentNode>,
    )

    @Serializable
    data class ParentNode(
        val oid: String
    )


}

/**
 * Map the GitHub GraphQL Repository node with extended content to the domain PullRequestExtended model that is used across the codebase.
 */
internal fun GitHubPullRequestContextResponse.Repository.toDomainPRExtended(
    owner: String,
    repo: String,
    baseCommit: String,
    prCommits: List<GitHubPullRequestCommit> = emptyList()
): PullRequestExtended =
    PullRequestExtended(
        owner = owner,
        repo = repo,
        number = pullRequest.number,
        title = pullRequest.title,
        body = pullRequest.body,
        createdAt = Instant.parse(pullRequest.createdAt),
        baseCommit = baseCommit,
        closingIssues = pullRequest.closingIssues.nodes.map { it.number.toString() },
        commits = prCommits.map {
            Commit(
                repoOwner = owner,
                repoName = repo,
                sha = it.sha,
                message = it.commit.message,
                committedDate = Instant.parse(it.commit.committer.date),
                parentHashes = it.parents.map { parent -> parent.sha }
            )
        },
    )
