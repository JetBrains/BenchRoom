package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.IssueSystemId
import org.jetbrains.research.benchmark.assistant.vcs.issue.FakeIssueService
import org.jetbrains.research.benchmark.assistant.vcs.issue.FakeIssueId
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class IssueResolvingFilterTest : PullRequestFilterTest() {

    val fakeGitHubIssueService = FakeIssueService(IssueSystemId.GITHUB)
    val mockPrService = mockk<PRService>()
    val filter: IssueResolvingFilter
    val fakeRepo = "repo"
    val fakeOwner = "owner"

    init {
        filter = IssueResolvingFilter(fakeGitHubIssueService, mockPrService)
    }

    @Test
    fun `test filter accepts PR that resolves an issue`() = runTest {
        val pr = TestDataFactory.dummyPullRequest(
            autoClosesIssue = true,
        )

        val result = filter.validate(pr)

        assertTrue(result, "PR that resolves an issue should be accepted")
    }

    @Test
    fun `filter rejects PR that does not resolve any issue`() = runTest {
        val pr = TestDataFactory.dummyPullRequest()

        assertFalse(filter.validate(pr), "PR that does not resolve any issue should be rejected")
    }

    @Test
    fun `test filter accepts PR with multiple resolved issues`() = runTest {
        val pr = TestDataFactory.dummyPullRequest(autoClosesIssues = 10)

        val result = filter.validate(pr)

        assertTrue(result, "PR that resolves multiple issues should be accepted")
    }

    @Test
    fun `filter rejects PR with non-related issue reference in title`() = runTest {
        val pr = TestDataFactory.dummyPullRequest(
            title = "Not related to issue #123"
        )
        fakeGitHubIssueService.addIssue(FakeIssueId(fakeOwner, fakeRepo, "123"))

        assertFalse(filter.validate(pr))
    }

    @Test
    fun `filter rejects PR with non-related issue reference in body`() = runTest {
        val pr = TestDataFactory.dummyPullRequest(
            body = "Not related to issue #123"
        )
        fakeGitHubIssueService.addIssue(FakeIssueId(fakeOwner, fakeRepo, "123"))

        assertFalse(filter.validate(pr))
    }

    @Test
    fun `filter rejects PR with non-related issue reference in commit message`() = runTest {
        val pr = TestDataFactory.dummyPullRequest(
            commits = listOf(TestDataFactory.dummyCommit(message =  "Not related to issue #123"))
        )
        fakeGitHubIssueService.addIssue(FakeIssueId(fakeOwner, fakeRepo, "123"))

        assertFalse(filter.validate(pr))
    }


    @Test
    fun `filter accepts PR with related issue reference in title`() = runTest {
        val pr = TestDataFactory.dummyPullRequest(
            title = "Fix #123"
        )
        fakeGitHubIssueService.addIssue(FakeIssueId(fakeOwner, fakeRepo, "123"))

        assertTrue(filter.validate(pr))
    }

    @Test
    fun `filter accepts PR with related issue reference in body`() = runTest {
        val pr = TestDataFactory.dummyPullRequest(
            body = "Fix #123"
        )
        fakeGitHubIssueService.addIssue(FakeIssueId(fakeOwner, fakeRepo, "123"))

        assertTrue(filter.validate(pr))
    }

    @Test
    fun `filter accepts PR with related issue reference in commit message`() = runTest {
        val pr = TestDataFactory.dummyPullRequest(
            commits = listOf(TestDataFactory.dummyCommit(message = "Fix #123"))
        )
        fakeGitHubIssueService.addIssue(FakeIssueId(fakeOwner, fakeRepo, "123"))
        assertTrue(filter.validate(pr))
    }

    @Test
    fun `filter accepts PR with related issue reference in second commit message`() = runTest {
        val pr = TestDataFactory.dummyPullRequest(
            commits = listOf(TestDataFactory.dummyCommit(message = "Absolute chonker"), TestDataFactory.dummyCommit(message = "Fix #123"))
        )
        fakeGitHubIssueService.addIssue(FakeIssueId(fakeOwner, fakeRepo, "123"))

        assertTrue(filter.validate(pr))
    }

    @Test
    fun `filter rejects PR with non-existent issue`() = runTest {
        val pr = TestDataFactory.dummyPullRequest(
            title = "Fix #123"
        )

        assertFalse(filter.validate(pr))
    }

    @Test
    fun `filter rejects PR with one non-existent and one existing issue`() = runTest {
        val pr = TestDataFactory.dummyPullRequest(
            title = "Fix non-related thing #123",
            body = "Fix #456"
        )

        fakeGitHubIssueService.addIssue(FakeIssueId(fakeOwner, fakeRepo, "456"))

        assertTrue(filter.validate(pr))
    }

}
