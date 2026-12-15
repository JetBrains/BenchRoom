package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import io.mockk.coEvery
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.BinaryCompositeJudge
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class TestUpdatedAPIsFilterTest : PullRequestFilterTest() {

    private val prService = mockk<PRService>()
    private val mockPatchValidator = mockk<BinaryCompositeJudge<String>>()
    private val pr = TestDataFactory.dummyPullRequest()

    val filter = TestUpdatedAPIsFilter(
        patchValidator = mockPatchValidator,
        prService = prService
    )

    @Test
    fun `test filter accepts PR with valid patch`() = runTest {
        // Mock the getDiffs function and patchValidator
        val mockDiffs = "mock diff content"
        coEvery { prService.getDiffs(pr.identifier) } returns mockDiffs
        coEvery { mockPatchValidator.evaluate(mockDiffs) } returns true

        val result = filter.validate(pr)

        assertTrue(result, "PR with valid patch should be accepted")
    }

    @Test
    fun `test filter rejects PR with invalid patch`() = runTest {
        // Mock the getDiffs function and patchValidator
        val mockDiffs = "mock diff content"
        coEvery { prService.getDiffs(pr.identifier) } returns mockDiffs
        coEvery { mockPatchValidator.evaluate(mockDiffs) } returns false

        val result = filter.validate(pr)

        assertFalse(result, "PR with invalid patch should be rejected")
    }

    @Test
    fun `test filter is expensive`() {
        assertTrue(filter.isExpensive, "TestNewAPIsFilter should be marked as expensive")
    }
}
