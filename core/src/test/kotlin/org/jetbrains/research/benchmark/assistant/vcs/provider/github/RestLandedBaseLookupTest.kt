package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubCommitPullRequest
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubPullRequestCommit
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertEquals

class RestLandedBaseLookupTest {
    // Responses are keyed by request path, so a wrong SHA, endpoint or page size gets no answer. getValue keeps a
    // stored null (GitHub's error envelope) instead of treating it as a missing path.
    private fun lookup(
        commits: Map<String, List<GitHubPullRequestCommit>?> = emptyMap(),
        pullRequests: Map<String, List<GitHubCommitPullRequest>?> = emptyMap(),
    ) = RestLandedBaseLookup(
        fetchCommits = { path -> commits.getValue(path) },
        fetchPullRequests = { path -> pullRequests.getValue(path) },
    )

    private val rebasedCommit = GitHubPullRequestCommit(
        sha = "9a5cd4bd",
        commit = GitHubPullRequestCommit.Details(
            message = "Replace the factory\n\nThe old factory is gone in Maven 4.",
            committer = GitHubPullRequestCommit.Signature("2026-11-11T08:00:00Z"),
            author = GitHubPullRequestCommit.Signature("2026-11-09T17:29:08Z"),
        ),
        parents = listOf(GitHubPullRequestCommit.Parent("a95c0160")),
    )

    @Test
    fun `listed commits keep sha, message, author date and parents`() = runTest {
        val listed = lookup(commits = mapOf("commits?sha=9a5cd4bd&per_page=3" to listOf(rebasedCommit)))
            .listCommitsFrom("9a5cd4bd", 3)

        val expectedKey = CommitKey(
            message = "Replace the factory\n\nThe old factory is gone in Maven 4.",
            authorDate = Instant.parse("2026-11-09T17:29:08Z"),
        )
        assertEquals(listOf(ListedCommit("9a5cd4bd", expectedKey, listOf("a95c0160"))), listed)
    }

    @Test
    fun `associated PR numbers are read from a full page request`() = runTest {
        val associated = listOf(GitHubCommitPullRequest(13919), GitHubCommitPullRequest(13926))

        val numbers = lookup(pullRequests = mapOf("commits/9a5cd4bd/pulls?per_page=100" to associated))
            .pullRequestsOf("9a5cd4bd")

        assertEquals(listOf(13919, 13926), numbers)
    }

    @Test
    fun `commit without associated PRs is an empty list`() = runTest {
        val numbers = lookup(pullRequests = mapOf("commits/a95c0160/pulls?per_page=100" to emptyList()))
            .pullRequestsOf("a95c0160")

        assertEquals(emptyList(), numbers)
    }

    @Test
    fun `error response for the commit-to-PR lookup propagates instead of reading as no PRs`() = runTest {
        val lookup = lookup(pullRequests = mapOf("commits/a95c0160/pulls?per_page=100" to null))

        assertThrows<IllegalStateException> { lookup.pullRequestsOf("a95c0160") }
    }

    @Test
    fun `error response for the commit list propagates`() = runTest {
        val lookup = lookup(commits = mapOf("commits?sha=merge&per_page=3" to null))

        assertThrows<IllegalStateException> { lookup.listCommitsFrom("merge", 3) }
    }
}
