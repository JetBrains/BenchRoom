package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FileChangeMode
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyCommit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExcludedDirectoriesCommitFilterTest {
    private val commitService = mockk<CommitService>()
    private val commit = dummyCommit()

    private fun accepts(directories: List<String>, vararg patches: FilePatch): Boolean {
        coEvery { commitService.getFilePatches(commit) } returns patches.toList()
        var accepted = false
        runTest { accepted = ExcludedDirectoriesCommitFilter(commitService, directories).validate(commit) }
        return accepted
    }

    private fun file(path: String, oldPath: String = path, mode: FileChangeMode = FileChangeMode.MODIFIED) =
        FilePatch(newPath = path, diff = "", oldPath = oldPath, mode = mode)

    @Test
    fun `a commit that only changes files in community is rejected`() {
        assertFalse(accepts(listOf("community/"), file("community/platform/A.kt"), file("community/platform/ATest.kt")))
    }

    @Test
    fun `a commit that also changes files outside community is accepted`() {
        assertTrue(accepts(listOf("community/"), file("community/platform/A.kt"), file("plugins/x/B.kt")))
    }

    @Test
    fun `a commit outside the excluded directories is accepted`() {
        assertTrue(accepts(listOf("community/"), file("plugins/x/B.kt")))
    }

    @Test
    fun `the directory is matched as a path prefix, not as a name anywhere in the path`() {
        assertTrue(accepts(listOf("community/"), file("plugins/community/B.kt")))
        assertTrue(accepts(listOf("community/"), file("community-tools/B.kt")))
    }

    @Test
    fun `the directory may be written without a trailing slash or with a leading one`() {
        assertFalse(accepts(listOf("community"), file("community/A.kt")))
        assertFalse(accepts(listOf("/community"), file("community/A.kt")))
        assertFalse(accepts(listOf("./community/"), file("community/A.kt")))
    }

    @Test
    fun `a file moved out of community counts as a change outside it`() {
        assertTrue(accepts(listOf("community/"), file("plugins/x/A.kt", oldPath = "community/A.kt", mode = FileChangeMode.RENAMED)))
    }

    @Test
    fun `an added or deleted file counts by its real path`() {
        assertFalse(accepts(listOf("community/"), file("community/New.kt", oldPath = "/dev/null", mode = FileChangeMode.ADDED)))
        assertFalse(accepts(listOf("community/"), file("/dev/null", oldPath = "community/Old.kt", mode = FileChangeMode.DELETED)))
    }

    @Test
    fun `any of several directories excludes`() {
        assertFalse(accepts(listOf("community/", "contrib/"), file("community/A.kt"), file("contrib/B.kt")))
    }

    @Test
    fun `no directories, or blank ones, exclude nothing`() {
        assertTrue(accepts(emptyList(), file("community/A.kt")))
        assertTrue(accepts(listOf(" ", "/"), file("community/A.kt")))
    }

    @Test
    fun `a commit without file changes is not rejected by this filter`() {
        assertTrue(accepts(listOf("community/")))
    }
}
