package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyCommit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ComplexityCommitFilterTest {
    private val mockCommitService = mockk<CommitService>()

    @Test
    fun `filter accepts commit with few changed files`() = runTest {
        val maxFiles = 30
        val filter = ComplexityCommitFilter(commitService = mockCommitService, maxFiles = maxFiles)
        val commit = dummyCommit()

        val changedFiles = List(5) { FilePatch("file$it.kt", "diff") }
        coEvery { mockCommitService.getFilePatches(commit) } returns changedFiles

        val result = filter.validate(commit)

        assertTrue(result, "Commit with 5 changed files should be accepted when maxFiles is $maxFiles")
    }

    @Test
    fun `filter rejects commit with too many changed files`() = runTest {
        val maxFiles = 30
        val filter = ComplexityCommitFilter(commitService = mockCommitService, maxFiles = maxFiles)
        val commit = dummyCommit()

        val changedFiles = List(31) { FilePatch("file$it.kt", "diff") }
        coEvery { mockCommitService.getFilePatches(commit) } returns changedFiles

        val result = filter.validate(commit)

        assertFalse(result, "Commit with 31 changed files should be rejected when maxFiles is $maxFiles")
    }

    @Test
    fun `filter accepts commit with exactly maxFiles changed files`() = runTest {
        val maxFiles = 30
        val filter = ComplexityCommitFilter(commitService = mockCommitService, maxFiles = maxFiles)
        val commit = dummyCommit()

        val changedFiles = List(30) { FilePatch("file$it.kt", "diff") }
        coEvery { mockCommitService.getFilePatches(commit) } returns changedFiles

        val result = filter.validate(commit)

        assertTrue(result, "Commit with exactly $maxFiles changed files should be accepted")
    }
}
