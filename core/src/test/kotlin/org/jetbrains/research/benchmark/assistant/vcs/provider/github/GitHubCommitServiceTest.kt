package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyCommit
import org.jetbrains.research.benchmark.assistant.util.getGitHubToken
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class GitHubCommitServiceTest {
    internal val realCommitService by lazy { GitHubCommitService(getGitHubToken()) }

    @Tag("external")
    @Test
    fun `getDiffs gets diffs from public repo`() = runTest {
        val commit = dummyCommit(
            owner = "JetBrains-Research",
            repo = "TestSpark",
            sha = "01e826fb2894a57407c0c99827be3642b91a8100",
        )
        val diffs = realCommitService.getDiffs(commit)
        val expectedChangedFile =
            "src/test/kotlin/org/jetbrains/research/testspark/actions/llm/LLMSampleSelectorTest.kt"
        assertTrue(
            diffs.contains(expectedChangedFile), "Expected diff to contain $expectedChangedFile"
        )
    }

    @Tag("external")
    @Test
    fun `getFilePatches gets patches from public repo`() = runTest {
        val commit = dummyCommit(
            owner = "JetBrains-Research",
            repo = "TestSpark",
            sha = "01e826fb2894a57407c0c99827be3642b91a8100",
        )

        val expectedChangedFile =
            "src/test/kotlin/org/jetbrains/research/testspark/actions/llm/LLMSampleSelectorTest.kt"
        val patches = realCommitService.getFilePatches(commit)
        assertEquals(patches.size, 1)
        assertEquals(patches.first().newPath, expectedChangedFile)
    }


    @Tag("external")
    @Test
    fun `isInBranch returns true for commit in development branch`() = runTest {
        // This commit exists in development branch history

        val isInBranch = realCommitService.isInBranch(
            dummyCommit(
                owner = "JetBrains-Research", repo = "TestSpark", sha = "01e826fb2894a57407c0c99827be3642b91a8100"
            ), branch = "development"
        )

        assertTrue(isInBranch, "Expected commit to be in development branch")
    }




    @Test
    @Tag("external")
    fun `isInBranch returns false for non-existent commit`() = runTest {
        // This commit doesn't exist
        val isInBranch = realCommitService.isInBranch(
            dummyCommit(
                owner = "JetBrains-Research", repo = "TestSpark", sha = "0000000000000000000000000000000000000000"

            ), branch = "main"
        )

        assertFalse(isInBranch, "Expected false for non-existent commit")
    }

    @Test
    @Tag("external")
    fun `isInBranch returns false for existing commit in other branch`() = runTest {
        val isInBranch = realCommitService.isInBranch(
            dummyCommit(
                owner = "JetBrains-Research", repo = "TestSpark", sha = "f8907bc4460da32c3f663b6f158aa0378f6e4d82"
            ),
            branch = "main",
        )

        assertFalse(isInBranch, "Expected false for commit in other branch")
    }


    @Tag("external")
    @Test
    fun `getCommits returns commits from real repo`() = runTest {
        // Search for commits mentioning a specific issue in TestSpark repo
        val commits = realCommitService.getCommits(
            owner = "JetBrains-Research", repo = "TestSpark", query = "support for 241"
        )

        assertEquals(1, commits.size, "Expected 1 commit to match query")
        val detectedCommit = commits.first()
        assertEquals("fef1054f6c3bdbe4a77da33f1e26938d148b1c35", detectedCommit.sha, "Expected commit to match query")
        assertContains(commits.first().message, "Return support for 241")
    }

    @Tag("external")
    @Test
    fun `getCommits returns commits containing the exact query`() = runTest {
        // Search for commits mentioning a specific issue in TestSpark repo
        val commits = realCommitService.getCommits(
            owner = "JetBrains-Research", repo = "TestSpark", query = "#241"
        )

        assertEquals(1, commits.size, "Expected 1 commit to match query")
        val detectedCommit = commits.first()
        assertNotEquals(
            "fef1054f6c3bdbe4a77da33f1e26938d148b1c35", detectedCommit.sha, "Expected commit to match query"
        )
        assertContains(commits.first().message, "#241")
    }



    @Tag("external")
    @Test
    fun `getPullRequests returns single pull request for a commit from open PR`() = runTest {
        val prs = realCommitService.getPullRequestsNumbers(
            dummyCommit(
                owner = "JetBrains-Research", repo = "TestSpark", sha = "db479385d06f6cbf161a6e7d6e45cdc62961ea1d"
            )

        )
        assertEquals(1, prs.size)
        assertEquals(367, prs[0])
    }

    @Tag("external")
    @Test
    fun `getPullRequests returns single pull request for a commit from merged PR`() = runTest {
        val prs = realCommitService.getPullRequestsNumbers(
            dummyCommit(
                owner = "JetBrains-Research", repo = "TestSpark", sha = "fd64b959f730e35b8b3dc245629ba3cdb3694191"
            )

        )
        assertEquals(1, prs.size)
        assertEquals(477, prs[0])
    }

    @Tag("external")
    @Test
    fun `getPullRequests returns single pull request for a merge commit`() = runTest {
        val prs = realCommitService.getPullRequestsNumbers(
            dummyCommit(
                owner = "JetBrains-Research", repo = "TestSpark", sha = "bb88903986f96ca6638b18ec3674a7ed08669a36"
            )
        )
        assertEquals(1, prs.size)
        assertEquals(461, prs[0])
    }

}
