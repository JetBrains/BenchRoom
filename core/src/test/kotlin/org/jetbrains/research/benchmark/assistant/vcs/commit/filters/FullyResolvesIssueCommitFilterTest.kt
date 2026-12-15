package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.IssueSystemId
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.jetbrains.research.benchmark.assistant.vcs.commit.FakeCommitService
import org.jetbrains.research.benchmark.assistant.vcs.issue.FakeIssueId
import org.jetbrains.research.benchmark.assistant.vcs.issue.FakeIssueService
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FullyResolvesIssueCommitFilterTest {

    private val issueService = FakeIssueService(IssueSystemId.YOUTRACK)
    private val commitService = FakeCommitService()
    private val filter = FullyResolvesIssueCommitFilter(issueService, commitService)


    private val owner = "owner"
    private val repo = "repo"
    private val issueId = "PROJ-123"

    @Test
    fun `accepts when the commit is the only one for the referenced issue`() = runTest {
        val commit = TestDataFactory.dummyCommit(
            owner = owner,
            repo = repo,
            sha = "A",
            message = "Fix $issueId"
        )

        issueService.addIssue(FakeIssueId(owner, repo, issueId))

        commitService.addCommit(TestDataFactory.dummyCommit(owner = owner, repo = repo, sha = "A", message = "Fix $issueId"))

        val result = filter.validate(commit)

        assertTrue(result)
    }

    @Test
    fun `rejects when it finds another commit for the same issue`() = runTest {
        val commit = TestDataFactory.dummyCommit(
            owner = owner,
            repo = repo,
            sha = "A",
            message = "Fix $issueId"
        )

        issueService.addIssue(FakeIssueId(owner, repo, issueId))

        commitService.addCommit(TestDataFactory.dummyCommit(owner = owner, repo = repo, sha = "A", message = "Fix $issueId"))
        commitService.addCommit(TestDataFactory.dummyCommit(owner = owner, repo = repo, sha = "ANOTHER", message = "Fix $issueId"))

        val result = filter.validate(commit)

        assertFalse(result)
    }

    @Test
    fun `accepts when commit references no existing issues`() = runTest {
        val commit = TestDataFactory.dummyCommit(
            owner = owner,
            repo = repo,
            sha = "A",
            message = "Minor refactoring without issue reference"
        )

        val result = filter.validate(commit)

        assertTrue(result)
    }
}
