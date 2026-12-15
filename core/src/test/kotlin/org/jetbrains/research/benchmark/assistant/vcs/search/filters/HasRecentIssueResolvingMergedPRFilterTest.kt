package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import io.mockk.coEvery
import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.time.Duration.Companion.days
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock

@ExtendWith(MockKExtension::class)
class HasRecentIssueResolvingMergedPRFilterTest : RepositoryFilterTest() {

    @Test
    fun `test filter accepts repository with issue-resolving PRs after cutoff date`() = runTest {
        // Setup
        val cutoffDate = Clock.System.now().minus(duration = 30.days)
        val mockRepoService = createMockRepoService()
        coEvery { 
            mockRepoService.hasMergedIssueResolvingPR(any(), any(), any(), cutoffDate)
        } returns true

        val filter = HasRecentIssueResolvingMergedPRFilter(cutoffDate, mockRepoService)
        val repo = createMockRepository()

        // Execute
        val result = filter.validate(repo)

        // Verify
        assertTrue(result, "Repository with issue-resolving PRs after cutoff date should be accepted")
    }

    @Test
    fun `test filter rejects repository with no issue-resolving PRs after cutoff date`() = runTest {
        // Setup
        val cutoffDate = Clock.System.now().minus(duration = 30.days)
        val mockRepoService = createMockRepoService()
        coEvery { 
            mockRepoService.hasMergedIssueResolvingPR(any(), any(), any(), cutoffDate)
        } returns false

        val filter = HasRecentIssueResolvingMergedPRFilter(cutoffDate, mockRepoService)
        val repo = createMockRepository()

        // Execute
        val result = filter.validate(repo)

        // Verify
        assertFalse(result, "Repository with no issue-resolving PRs after cutoff date should be rejected")
    }
}
