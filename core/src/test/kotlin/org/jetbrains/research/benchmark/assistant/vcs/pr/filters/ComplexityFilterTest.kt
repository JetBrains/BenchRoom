package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import io.mockk.coEvery
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class ComplexityFilterTest : PullRequestFilterTest() {

    private val mockPrService = mockk<PRService>()
    val pr = TestDataFactory.dummyPullRequest()


    @Test
    fun `test filter accepts PR with few changed files`() = runTest {
        val filter = ComplexityFilter(prService = mockPrService, maxFiles = 30)
        // Mock the PRService to return 5 files
        coEvery { mockPrService.getFilePatches(any()) } returns createChangedFiles(5)

        val result = filter.validate(pr)

        assertTrue(result, "PR with 5 changed files should be accepted for kee")
    }

    @Test
    fun `test filter rejects PR with too many changed files`() = runTest {
        val filter = ComplexityFilter(prService = mockPrService, maxFiles = 30)
        coEvery { mockPrService.getFilePatches(any()) } returns createChangedFiles(31)

        val result = filter.validate(pr)

        assertFalse(result, "PR with 31 changed files should be rejected")
    }
}
