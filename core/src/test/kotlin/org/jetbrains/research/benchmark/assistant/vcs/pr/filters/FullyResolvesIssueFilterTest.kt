package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.IssueSystemId
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.FakeCommitService
import org.jetbrains.research.benchmark.assistant.vcs.issue.FakeIssueId
import org.jetbrains.research.benchmark.assistant.vcs.issue.FakeIssueService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FullyResolvesIssueTest {

    // ----- Unit tests with Fake services  -----

    private val issueService = FakeIssueService(IssueSystemId.YOUTRACK)
    private val commitService = FakeCommitService()
    private val filter = FullyResolvesIssueFilter(issueService, commitService)

    private val owner = "owner"
    private val repo = "repo"
    private val issueId = "PROJ-123"

    @Test
    fun `accepts when all commits for the referenced issue are in the PR`() = runTest {
        val commitA = TestDataFactory.dummyCommit(sha = "A", message = "Fix $issueId")
        val commitB = TestDataFactory.dummyCommit(sha = "B", message = "Fix $issueId")
        val pr: PullRequest = TestDataFactory.dummyPullRequest(
            owner = owner,
            repo = repo,
            title = "Fix $issueId",
            commits = listOf(commitA, commitB)
        )

        // Mark the issue as existing so the filter can resolve its references.
        issueService.addIssue(FakeIssueId(owner, repo, issueId))

        // Add commits to fake service
        commitService.addCommit(TestDataFactory.dummyCommit(sha = "A", message = "Fix $issueId", owner = owner, repo = repo))
        commitService.addCommit(TestDataFactory.dummyCommit(sha = "B", message = "Fix $issueId", owner = owner, repo = repo))

        val result = filter.validate(pr)

        assertTrue(result)
    }

    @Test
    fun `rejects when it finds a commit not contained in the PR`() = runTest {
        val commitA: Commit = TestDataFactory.dummyCommit(sha = "A", message = "Fix $issueId")
        val pr = TestDataFactory.dummyPullRequest(
            owner = owner,
            repo = repo,
            body = "This closes $issueId",
            commits = listOf(commitA)
        )

        issueService.addIssue(FakeIssueId(owner, repo, issueId))

        commitService.addCommit(TestDataFactory.dummyCommit(sha = "A", message = "Fix $issueId", owner = owner, repo = repo))
        commitService.addCommit(TestDataFactory.dummyCommit(
            sha = "EXTRA",
            message = "Fix $issueId",
            owner = owner,
            repo = repo,
            committedDate = Instant.parse("2025-10-28T12:25:29Z"),
            parentHashes = listOf("A DIFFERENT PARENT"))
        )

        val result = filter.validate(pr)

        assertFalse(result)
    }

    @Test
    fun `accepts when PR references no existing issues`() = runTest {
        val pr = TestDataFactory.dummyPullRequest(
            owner = owner,
            repo = repo,
            title = "Minor refactoring without issue reference",
            commits = listOf(TestDataFactory.dummyCommit(sha = "A"))
        )

        val result = filter.validate(pr)

        assertTrue(result)
    }
}
