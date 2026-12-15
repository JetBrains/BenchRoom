package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.IssueSystemId
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyCommit
import org.jetbrains.research.benchmark.assistant.vcs.issue.FakeIssueId
import org.jetbrains.research.benchmark.assistant.vcs.issue.FakeIssueService
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IssueResolvingCommitFilterTest {
    private companion object {
        const val VALID_ISSUE_ID = "TEST-123"
        const val INVALID_ISSUE_ID = "TEST-999"
        const val SECOND_ISSUE_ID = "OTHER-999"
    }

    private val fakeIssueService = FakeIssueService(IssueSystemId.YOUTRACK)
    private val filter = IssueResolvingCommitFilter(fakeIssueService)

    @Test
    fun `filter accepts commit with valid issue reference`() = runTest {
        val commit = dummyCommit(message = "fixes $VALID_ISSUE_ID")
        fakeIssueService.addIssue(FakeIssueId(commit.repoOwner, commit.repoName, VALID_ISSUE_ID))

        val result = filter.validate(commit)

        assertTrue(result, "Commit with valid issue reference should be accepted")
    }

    @Test
    fun `filter rejects commit with no issue reference`() = runTest {
        val commit = dummyCommit(message = "refactor some code")

        val result = filter.validate(commit)

        assertFalse(result, "Commit with no issue reference should be rejected")
    }

    @Test
    fun `filter rejects commit with invalid issue reference`() = runTest {
        val commit = dummyCommit(message = "fixes $INVALID_ISSUE_ID")

        val result = filter.validate(commit)

        assertFalse(result, "Commit with invalid issue reference should be rejected")
    }

    @Test
    fun `filter accepts commit if at least one issue reference is valid`() = runTest {
        val commit = dummyCommit(message = "fixes $VALID_ISSUE_ID and $SECOND_ISSUE_ID")
        fakeIssueService.addIssue(FakeIssueId(commit.repoOwner, commit.repoName, VALID_ISSUE_ID))

        val result = filter.validate(commit)

        assertTrue(result, "Commit with at least one valid issue reference should be accepted")
    }
}
