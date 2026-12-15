package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyCommit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TestNewAPIsCommitFilterTest {
    private val mockPatchValidator = mockk<AIJudge<String, Boolean>>()
    private val mockCommitService = mockk<CommitService>()
    private val filter = TestNewAPIsCommitFilter(mockPatchValidator, mockCommitService)

    @Test
    fun `test filter accepts commit with valid patch`() = runTest {
        val commit = dummyCommit()
        val patch = "valid patch"
        coEvery { mockCommitService.getDiffs(commit) } returns patch
        coEvery { mockPatchValidator.evaluate(patch) } returns true

        val result = filter.validate(commit)

        assertTrue(result, "Commit with valid patch should be accepted")
    }

    @Test
    fun `test filter rejects commit with invalid patch`() = runTest {
        val commit = dummyCommit()
        val patch = "invalid patch"
        coEvery { mockCommitService.getDiffs(commit) } returns patch
        coEvery { mockPatchValidator.evaluate(patch) } returns false

        val result = filter.validate(commit)

        assertFalse(result, "Commit with invalid patch should be rejected")
    }
}
