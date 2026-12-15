package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.vcs.pr.BaseCommitResolution.Resolved
import org.jetbrains.research.benchmark.assistant.vcs.pr.BaseCommitResolution.Unresolved
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubPullRequestContextResponse
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class GitHubLandedBaseTest {
    private val prNumber = 13919
    private val baseRefOid = "stale-base"

    private fun key(name: String, minute: Int) = CommitKey(name, Instant.parse("2026-11-09T17:%02d:00Z".format(minute)))

    private val first = key("Replace the factory", 29)
    private val second = key("Mark the API types", 9)

    private class FakeLookup(
        private val history: List<ListedCommit> = emptyList(),
        private val pullRequests: Map<String, List<Int>> = emptyMap(),
    ) : LandedBaseLookup {
        val calls = mutableListOf<String>()

        override suspend fun listCommitsFrom(sha: String, count: Int): List<ListedCommit> {
            calls += "list $sha $count"
            return history.take(count)
        }

        override suspend fun pullRequestsOf(sha: String): List<Int> {
            calls += "pulls $sha"
            return pullRequests[sha].orEmpty()
        }
    }

    private fun pullRequest(
        mergeKey: CommitKey? = second,
        parents: List<String> = listOf("landed-1"),
        commitCount: Int = 2,
    ) = GitHubPullRequestContextResponse.PullRequest(
        number = prNumber,
        title = "title",
        body = "body",
        createdAt = "2026-11-09T00:00:00Z",
        baseRefOid = baseRefOid,
        closingIssues = GitHubPullRequestContextResponse.IssueConnection(emptyList()),
        commits = GitHubPullRequestContextResponse.CountConnection(commitCount),
        mergeCommit = mergeKey?.let {
            GitHubPullRequestContextResponse.MergeCommit(
                oid = "merge",
                message = it.message,
                authoredDate = it.authorDate.toString(),
                parents = GitHubPullRequestContextResponse.ParentConnection(
                    totalCount = parents.size,
                    nodes = parents.map { oid -> GitHubPullRequestContextResponse.ParentNode(oid) },
                ),
            )
        },
    )

    private val rebasedHistory = listOf(
        ListedCommit("merge", second, listOf("landed-1")),
        ListedCommit("landed-1", first, listOf("base")),
        ListedCommit("base", key("Someone else's change", 46), listOf("older")),
    )

    @Test
    fun `case 1 - PR without merge commit keeps baseRefOid without calls`() = runTest {
        val lookup = FakeLookup()

        assertIs<Unresolved>(resolveGitHubBase(pullRequest(mergeKey = null), listOf(first, second), lookup))
        assertEquals(emptyList(), lookup.calls)
    }

    @Test
    fun `case 2 - merge-commit PR keeps baseRefOid without calls`() = runTest {
        val lookup = FakeLookup()

        val resolution = resolveGitHubBase(pullRequest(parents = listOf("target", "head")), listOf(first, second), lookup)

        assertEquals(Resolved(baseRefOid), resolution)
        assertEquals(emptyList(), lookup.calls)
    }

    @Test
    fun `case 3 - squash on an unmoved base keeps baseRefOid without calls`() = runTest {
        val lookup = FakeLookup()

        val resolution = resolveGitHubBase(pullRequest(key("PR title", 50), listOf(baseRefOid)), listOf(first, second), lookup)

        assertEquals(Resolved(baseRefOid), resolution)
        assertEquals(emptyList(), lookup.calls)
    }

    @Test
    fun `case 3 - rebase that landed one commit on an unmoved base makes no calls`() = runTest {
        val lookup = FakeLookup(rebasedHistory)

        val resolution = resolveGitHubBase(pullRequest(second, listOf(baseRefOid)), listOf(first, second), lookup)

        assertEquals(Resolved(baseRefOid), resolution)
        assertEquals(emptyList(), lookup.calls)
    }

    @Test
    fun `case 4 - one-commit PR uses the merge commit's parent without calls`() = runTest {
        val lookup = FakeLookup()

        val resolution = resolveGitHubBase(pullRequest(first, listOf("moved-base"), commitCount = 1), listOf(first), lookup)

        assertEquals(Resolved("moved-base"), resolution)
        assertEquals(emptyList(), lookup.calls)
    }

    @Test
    fun `case 5 - rebase of a PR longer than the fetched page keeps baseRefOid without calls`() = runTest {
        val lookup = FakeLookup()
        val firstPage = (0 until 30).map { key("commit $it", it) }

        val resolution = resolveGitHubBase(pullRequest(key("commit 30", 30), commitCount = 31), firstPage, lookup)

        assertIs<Unresolved>(resolution)
        assertEquals(emptyList(), lookup.calls)
    }

    @Test
    fun `case 6 - squash of a multi-commit PR uses the merge commit's parent without calls`() = runTest {
        val lookup = FakeLookup()

        val resolution = resolveGitHubBase(pullRequest(key("PR title", 50), listOf("moved-base")), listOf(first, second), lookup)

        assertEquals(Resolved("moved-base"), resolution)
        assertEquals(emptyList(), lookup.calls)
    }

    @Test
    fun `case 7 - rebase on a moved base is confirmed by commit-to-PR association`() = runTest {
        val lookup = FakeLookup(rebasedHistory, mapOf("base" to listOf(13926), "landed-1" to listOf(prNumber)))

        val resolution = resolveGitHubBase(pullRequest(), listOf(first, second), lookup)

        assertEquals(Resolved("base"), resolution)
        assertEquals(listOf("list merge 3", "pulls base", "pulls landed-1"), lookup.calls)
    }

    @Test
    fun `case 7 - rebase on an unmoved base costs one call`() = runTest {
        val history = rebasedHistory.map { if (it.sha == "base") it.copy(sha = baseRefOid) else it }
            .map { if (it.sha == "landed-1") it.copy(parents = listOf(baseRefOid)) else it }
        val lookup = FakeLookup(history)

        val resolution = resolveGitHubBase(pullRequest(), listOf(first, second), lookup)

        assertEquals(Resolved(baseRefOid), resolution)
        assertEquals(listOf("list merge 3"), lookup.calls)
    }

    @Test
    fun `case 7 - rebase that dropped an empty commit still finds the base`() = runTest {
        val dropped = key("Became empty", 1)
        val lookup = FakeLookup(rebasedHistory, mapOf("base" to listOf(13926), "landed-1" to listOf(prNumber)))

        val resolution = resolveGitHubBase(pullRequest(commitCount = 3), listOf(dropped, first, second), lookup)

        assertEquals(Resolved("base"), resolution)
    }

    @Test
    fun `case 7 - candidate associated with the PR is unresolved`() = runTest {
        val lookup = FakeLookup(rebasedHistory, mapOf("base" to listOf(prNumber), "landed-1" to listOf(prNumber)))

        assertIs<Unresolved>(resolveGitHubBase(pullRequest(), listOf(first, second), lookup))
        assertEquals(listOf("list merge 3", "pulls base"), lookup.calls)
    }

    @Test
    fun `case 7 - candidate with a truncated association list is unresolved`() = runTest {
        // GitHub returns at most 100 associated PRs per page, so a full page may hide this PR on the next one.
        val crowded = (1..100).toList()
        val lookup = FakeLookup(rebasedHistory, mapOf("base" to crowded, "landed-1" to listOf(prNumber)))

        assertIs<Unresolved>(resolveGitHubBase(pullRequest(), listOf(first, second), lookup))
    }

    @Test
    fun `case 7 - lowest rebased commit not associated with the PR is unresolved`() = runTest {
        val lookup = FakeLookup(rebasedHistory, mapOf("base" to listOf(13926), "landed-1" to listOf(13926)))

        assertIs<Unresolved>(resolveGitHubBase(pullRequest(), listOf(first, second), lookup))
    }

    @Test
    fun `case 7 - history out of first-parent order is unresolved`() = runTest {
        val history = listOf(rebasedHistory[0].copy(parents = listOf("side")), rebasedHistory[1], rebasedHistory[2])
        val lookup = FakeLookup(history, mapOf("base" to listOf(13926), "landed-1" to listOf(prNumber)))

        assertIs<Unresolved>(resolveGitHubBase(pullRequest(), listOf(first, second), lookup))
    }

    @Test
    fun `case 7 - history that ends inside the rebased commits is unresolved`() = runTest {
        val lookup = FakeLookup(rebasedHistory.take(2))

        assertIs<Unresolved>(resolveGitHubBase(pullRequest(), listOf(first, second), lookup))
    }

    @Test
    fun `case 7 - history not starting at the merge commit is unresolved`() = runTest {
        val lookup = FakeLookup(rebasedHistory.drop(1), mapOf("base" to listOf(13926), "landed-1" to listOf(prNumber)))

        assertIs<Unresolved>(resolveGitHubBase(pullRequest(), listOf(first, second), lookup))
    }

    @Test
    fun `case 7 - squash misread as a rebase still resolves to the squash commit's parent`() = runTest {
        val history = listOf(ListedCommit("merge", second, listOf("base")), rebasedHistory[2])
        val lookup = FakeLookup(history, mapOf("base" to listOf(13926), "merge" to listOf(prNumber)))

        val resolution = resolveGitHubBase(pullRequest(parents = listOf("base")), listOf(first, second), lookup)

        assertEquals(Resolved("base"), resolution)
    }

    @Test
    fun `case 8 - merge commit matching an earlier PR commit keeps baseRefOid without calls`() = runTest {
        val lookup = FakeLookup()

        assertIs<Unresolved>(resolveGitHubBase(pullRequest(first), listOf(first, second), lookup))
        assertEquals(emptyList(), lookup.calls)
    }

    @Test
    fun `case 8 - key shared by the last and an earlier PR commit keeps baseRefOid without calls`() = runTest {
        val lookup = FakeLookup()

        val resolution = resolveGitHubBase(pullRequest(second, commitCount = 3), listOf(second, first, second), lookup)

        assertIs<Unresolved>(resolution)
        assertEquals(emptyList(), lookup.calls)
    }
}
