package org.jetbrains.research.benchmark.assistant.vcs.pr

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlin.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit

@Serializable
data class PullRequest(
    val owner: String,
    val repo: String,
    val number: Int,
    val title: String,
    val body: String,
    val mergedAt: String,
    val createdAt: String,
    val author: List<String>,
    val url: String,
    val closingIssuesReferences: Int,
    val commits: List<Commit>
) {
    val id: String get() = "$owner/$repo#$number"

    override fun toString(): String = "PR URL: $url"

    @Transient
    val logger = LoggerFactory.create(PullRequest::class)

    @Transient
    val identifier = PRIdentifier(owner, repo, number)
}

@Serializable
data class PullRequestExtended(
    val number: Int,
    val title: String,
    val body: String,
    val createdAt: Instant,
    val baseCommit: String,
    val owner: String,
    val repo: String,
    val closingIssues: List<String>, // List of Issue numbers linked to vcs
    val commits: List<Commit>
) {
    val firstCommitDate: Instant
        get() = commits.firstOrNull()?.committedDate ?: Instant.DISTANT_PAST
}

fun PullRequestExtended.toPullRequest(): PullRequest = PullRequest(
    owner = owner,
    repo = repo,
    number = number,
    title = title,
    body = body,
    mergedAt = "",
    createdAt = createdAt.toString(),
    author = emptyList(),
    url = "",
    closingIssuesReferences = closingIssues.size,
    commits = commits,
)

data class PRIdentifier(
    val repoOwner: String,
    val repoName: String,
    val pullNumber: Int
)
