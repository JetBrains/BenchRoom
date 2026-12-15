package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.vcs.pr.BaseCommitResolution
import org.jetbrains.research.benchmark.assistant.vcs.pr.BaseCommitResolution.Resolved
import org.jetbrains.research.benchmark.assistant.vcs.pr.BaseCommitResolution.Unresolved
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubCommitPullRequest
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubPullRequestCommit
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubPullRequestContextResponse

/** A rebase keeps a commit's message and author date; a squash commit gets the PR title and the merge time. */
internal data class CommitKey(val message: String, val authorDate: Instant)

internal data class ListedCommit(val sha: String, val key: CommitKey, val parents: List<String>)

internal interface LandedBaseLookup {
    suspend fun listCommitsFrom(sha: String, count: Int): List<ListedCommit>
    suspend fun pullRequestsOf(sha: String): List<Int>
}

/**
 * The REST helper returns null for GitHub's error envelope (e.g. 404 or 5xx). An empty association list would read as
 * "not part of the PR" and pass a boundary check, so an error must propagate (and the PR be retried) instead.
 */
internal class RestLandedBaseLookup(
    private val fetchCommits: suspend (path: String) -> List<GitHubPullRequestCommit>?,
    private val fetchPullRequests: suspend (path: String) -> List<GitHubCommitPullRequest>?,
) : LandedBaseLookup {
    override suspend fun listCommitsFrom(sha: String, count: Int): List<ListedCommit> {
        val path = "commits?sha=$sha&per_page=$count"
        return fetchCommits(path).orApiError(path).map { ListedCommit(it.sha, it.key(), it.parents.map { p -> p.sha }) }
    }

    override suspend fun pullRequestsOf(sha: String): List<Int> {
        val path = "commits/$sha/pulls?per_page=$MAX_ASSOCIATED_PRS"
        return fetchPullRequests(path).orApiError(path).map { it.number }
    }

    private fun <T> T?.orApiError(path: String): T = this ?: throw IllegalStateException("GitHub returned an error for $path")
}

internal fun GitHubPullRequestCommit.key() = CommitKey(commit.message, Instant.parse(commit.author.date))

/**
 * `baseRefOid` is the base-branch tip when the PR's base was last updated; after a squash or rebase merge the branch
 * may have moved on. The cases are tried in order and all but a multi-commit rebase are decided from the PR query
 * alone, so the extra REST calls are spent only there. Merge-commit PRs keep `baseRefOid`: the PR diff is relative
 * to the fork point, which it matched in every sample.
 *
 * @param prCommitKeys PR's commits in PR order, as fetched; only a complete list can tell a squash from a rebase.
 */
internal suspend fun resolveGitHubBase(
    pullRequest: GitHubPullRequestContextResponse.PullRequest,
    prCommitKeys: List<CommitKey>,
    lookup: LandedBaseLookup,
): BaseCommitResolution {
    val baseRefOid = pullRequest.baseRefOid
    val mergeCommit = pullRequest.mergeCommit ?: return Unresolved("PR has no merge commit")
    if (mergeCommit.parents.totalCount > 1) return Resolved(baseRefOid)
    val parent = mergeCommit.parents.nodes.singleOrNull()?.oid
        ?: return Unresolved("merge commit ${mergeCommit.oid} has no parent")
    if (parent == baseRefOid) return Resolved(baseRefOid)
    val commitCount = pullRequest.commits.totalCount
    if (commitCount == 1) return Resolved(parent)
    if (commitCount > prCommitKeys.size) {
        return Unresolved("only ${prCommitKeys.size} of $commitCount PR commits were fetched")
    }
    val mergeKey = CommitKey(mergeCommit.message, Instant.parse(mergeCommit.authoredDate))
    val matchingIndices = prCommitKeys.indices.filter { prCommitKeys[it] == mergeKey }
    return when (matchingIndices) {
        emptyList<Int>() -> Resolved(parent)
        listOf(prCommitKeys.lastIndex) -> {
            val rebase = Rebase(mergeCommit.oid, pullRequest.number, baseRefOid, prCommitKeys.toSet(), commitCount)
            findBaseBelowRebasedCommits(rebase, lookup)
        }
        else -> Unresolved("merge commit ${mergeCommit.oid} matches an earlier PR commit")
    }
}

internal data class Rebase(
    val mergeCommitOid: String,
    val prNumber: Int,
    val baseRefOid: String,
    val prCommitKeys: Set<CommitKey>,
    val prCommitCount: Int,
)

/**
 * The listed history is not guaranteed to be first-parent order, so every step is checked against the previous
 * commit's parent. GitHub drops commits that became empty while rebasing, so fewer steps than PR commits is fine.
 * The key match only proposes the boundary; landing exactly on `baseRefOid`, or GitHub's commit-to-PR
 * association, confirms it.
 */
internal suspend fun findBaseBelowRebasedCommits(rebase: Rebase, lookup: LandedBaseLookup): BaseCommitResolution {
    val listed = lookup.listCommitsFrom(rebase.mergeCommitOid, minOf(rebase.prCommitCount + 1, MAX_LISTED_COMMITS))
    if (listed.firstOrNull()?.sha != rebase.mergeCommitOid) {
        return Unresolved("listed history does not start at merge commit ${rebase.mergeCommitOid}")
    }
    var index = 0
    while (listed[index].key in rebase.prCommitKeys) {
        val next = listed.getOrNull(index + 1)
            ?: return Unresolved("listed history ended inside the rebased commits")
        if (listed[index].parents != listOf(next.sha)) {
            return Unresolved("${next.sha} is not the only parent of ${listed[index].sha}")
        }
        index++
    }
    if (index == 0) return Unresolved("merge commit ${rebase.mergeCommitOid} does not match a PR commit when listed")
    val candidate = listed[index].sha
    if (candidate == rebase.baseRefOid) return Resolved(candidate)
    return when {
        !isOutsidePullRequest(candidate, rebase.prNumber, lookup) ->
            Unresolved("candidate base $candidate may belong to the PR")
        rebase.prNumber !in lookup.pullRequestsOf(listed[index - 1].sha) ->
            Unresolved("lowest rebased commit ${listed[index - 1].sha} is not associated with the PR")
        else -> Resolved(candidate)
    }
}

private suspend fun isOutsidePullRequest(sha: String, prNumber: Int, lookup: LandedBaseLookup): Boolean {
    val pullRequests = lookup.pullRequestsOf(sha)
    return prNumber !in pullRequests && pullRequests.size < MAX_ASSOCIATED_PRS
}

internal const val MAX_LISTED_COMMITS = 100
internal const val MAX_ASSOCIATED_PRS = 100
