package org.jetbrains.research.benchmark.assistant.vcs.provider.github.response

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlin.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest as DomainPullRequest

@Serializable
internal data class GitHubListMergedPrsResponse(
    val data: Data
) {

    @Serializable
    data class Data(
        val repository: Repository
    )

    @Serializable
    data class Repository(
        val pullRequests: PullRequestConnection
    )

    @Serializable
    data class PullRequestConnection(
        val pageInfo: GitHubPageInfo,
        val nodes: List<PullRequest>
    )

    @Serializable
    data class PullRequest(
        val number: Int,
        val title: String,
        val body: String,
        val mergedAt: String,
        val createdAt: String,
        val author: Author?,
        val url: String,
        val closingIssuesReferences: ClosingIssuesReferences,
        val commits: CommitConnection
    ) {
        override fun toString(): String = "PR URL: $url"

        @Transient
        val logger = LoggerFactory.create(PullRequest::class)


        @Serializable
        data class ClosingIssuesReferences(
            val totalCount: Int
        )
    }

    @Serializable
    data class CommitConnection(
        val nodes: List<CommitNode>
    )

    @Serializable
    data class CommitNode(
        val commit: Commit
    )

    @Serializable
    data class Commit(
        val oid: String,
        val committedDate: String,
        val message: String,
    )

    @Serializable
    data class Author(
        val login: String
    )
}

/**
 * Map the GitHub GraphQL PR node to the domain PullRequest model that is used across the codebase.
 */
internal fun GitHubListMergedPrsResponse.PullRequest.toDomainPullRequest(owner: String, repo: String): DomainPullRequest =
    DomainPullRequest(
        owner = owner,
        repo = repo,
        number = number,
        title = title,
        body = body,
        mergedAt = mergedAt,
        createdAt = createdAt,
        author = listOfNotNull(author?.login),
        url = url,
        closingIssuesReferences = closingIssuesReferences.totalCount,
        commits = commits.nodes.map { Commit(
            repoOwner = repo,
            repoName = owner,
            sha = it.commit.oid,
            message = it.commit.message,
            committedDate = Instant.parse(it.commit.committedDate),
            // Is not used
            parentHashes = emptyList()
        ) }
    )
