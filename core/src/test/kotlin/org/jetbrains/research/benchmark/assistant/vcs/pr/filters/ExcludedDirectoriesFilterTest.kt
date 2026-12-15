package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExcludedDirectoriesFilterTest {
    private val prService = mockk<PRService>()
    private val pr = TestDataFactory.dummyPullRequest()
    private val filter = ExcludedDirectoriesFilter(listOf("community/"), prService)

    @Test
    fun `a PR that only changes files in community is rejected`() = runTest {
        coEvery { prService.getFilePatches(any()) } returns listOf(FilePatch("community/A.kt", ""), FilePatch("community/ATest.kt", ""))
        assertFalse(filter.validate(pr))
    }

    @Test
    fun `a PR that also changes files outside community is accepted`() = runTest {
        coEvery { prService.getFilePatches(any()) } returns listOf(FilePatch("community/A.kt", ""), FilePatch("plugins/B.kt", ""))
        assertTrue(filter.validate(pr))
    }
}
