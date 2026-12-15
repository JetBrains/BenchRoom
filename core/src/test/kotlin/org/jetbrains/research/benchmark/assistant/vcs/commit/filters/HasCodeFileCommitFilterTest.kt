package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyCommit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HasCodeFileCommitFilterTest {
    val mockCommitService = mockk<CommitService>()

    val filter: CommitFilter = HasCodeFileCommitFilter(
        commitService = mockCommitService,
        fileExtensions = listOf("kt")
    )

    @Test
    fun `commit with only test change is rejected`() = runTest {
        val commit = dummyCommit()
        coEvery { mockCommitService.getFilePatches(commit) } returns listOf(TestDataFactory.testFilePatch)
        assertFalse(filter.validate(commit), "Commit with only test change should be rejected")
    }

    @Test
    fun `commit with only code change is accepted`() = runTest {
        val commit = dummyCommit()
        coEvery { mockCommitService.getFilePatches(commit) } returns listOf(TestDataFactory.codeFilePatch)
        assertTrue(filter.validate(commit), "Commit with only code change should be accepted")
    }
}