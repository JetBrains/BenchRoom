package org.jetbrains.research.benchmark.assistant.search

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.filters.CommitFilter
import org.jetbrains.research.benchmark.assistant.vcs.repository.FakeRepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

class CommitSearcherTest {

    val commit1 = TestDataFactory.dummyCommit(sha = "sha1")
    val commit2 = TestDataFactory.dummyCommit(sha = "sha2")
    val commit3 = TestDataFactory.dummyCommit(sha = "sha3")
    val commit4 = TestDataFactory.dummyCommit(sha = "sha4")

    val fakeRepoService = FakeRepoService()
    val searcher = createCommitSearcher(fakeRepoService)

    @Test
    fun `findValidCommits returns all commits when no filters are applied`() = runTest {
        fakeRepoService.addCommits(commitsList = listOf(commit1, commit2, commit3))

        val result = searcher.findValidCommits("owner", "repo", emptyList(), 10)

        assertContains(result.items, commit1)
        assertContains(result.items, commit2)
        assertContains(result.items, commit3)
    }

    @Test
    fun `findValidCommits returns only commits that pass filters`() = runTest {
        fakeRepoService.addCommits(commitsList = listOf(commit1, commit2, commit3))
        val filters = listOf(FakeCommitFilter(listOf(commit1, commit2)))

        val result = searcher.findValidCommits("owner", "repo", filters, 10)

        assertContains(result.items, commit1)
        assertContains(result.items, commit2)
        assertFalse(result.items.contains(commit3), "Expected commit3 to be filtered out")
    }

    @Test
    fun `findValidCommits caps number of commits returned`() = runTest {
        fakeRepoService.addCommits(commitsList = listOf(commit1, commit2, commit3))
        val result = searcher.findValidCommits("owner", "repo", emptyList(), 1)
        assertEquals(1, result.items.size, "Expected only one commit to be returned")
    }

    @Test
    fun `findValidCommits continues where it left off on same page`() = runTest {
        fakeRepoService.addCommits(commitsList = listOf(commit1, commit2, commit3))
        val result1 = searcher.findValidCommits("owner", "repo", emptyList(), 1)
        val result2 = searcher.findValidCommits("owner", "repo", emptyList(), 10, cursor = result1.cursor)

        assertEquals(1, result1.items.size, "Expected only one commit to be returned in first search")
        assertEquals(2, result2.items.size, "Expected two commits to be returned in second search")
        assertFalse(result2.items.any { result1.items.contains(it) }, "Expected second search to find new commits")
    }

    @Test
    fun `findValidCommits continues where it left off on second page`() = runTest {
        val fakeRepoService = FakeRepoService(pageLimit = 2)
        val searcher = createCommitSearcher(fakeRepoService)

        fakeRepoService.addCommits(commitsList = listOf(commit1, commit2, commit3, commit4))
        val result1 = searcher.findValidCommits("owner", "repo", emptyList(), 3)
        val result2 = searcher.findValidCommits("owner", "repo", emptyList(), 10, cursor = result1.cursor)

        assertEquals(3, result1.items.size, "Expected only three commits to be returned")
        assertEquals(1, result2.items.size, "Expected one commit to be returned in second search")
        assertFalse(result2.items.any { result1.items.contains(it) }, "Expected second search to find new commits")
    }

    @Test
    fun `findValidCommits continues where it left off on page limit`() = runTest {
        val fakeRepoService = FakeRepoService(pageLimit = 2)
        val searcher = createCommitSearcher(fakeRepoService)

        fakeRepoService.addCommits(commitsList = listOf(commit1, commit2, commit3, commit4))
        val result1 = searcher.findValidCommits("owner", "repo", emptyList(), 2)
        val result2 = searcher.findValidCommits("owner", "repo", emptyList(), 10, cursor = result1.cursor)

        assertEquals(2, result1.items.size, "Expected only two commits to be returned")
        assertEquals(2, result2.items.size, "Expected two commits to be returned in second search")
        assertFalse(result2.items.any { result1.items.contains(it) }, "Expected second search to find new commits")
    }

    @Test
    fun `findValidCommits includes error message when error occurs`() = runTest {
        val errorMessage = "Test error"

        fakeRepoService.setCommitError(owner = "owner", repo = "repo", error = Exception("Test error"))

        val result = searcher.findValidCommits("owner", "repo", emptyList(), 10)

        assertNotNull(result.exception, "Expected an exception in the result")
        assertTrue(result.exception?.message?.contains(errorMessage) == true, "Expected exception message to contain the error")
    }

    @Test
    fun `findValidCommits retries from initial cursor when InvalidCursorException occurs`() = runTest {
        fakeRepoService.addCommits(commitsList = listOf(commit1, commit2, commit3))

        val result = searcher.findValidCommits("owner", "repo", emptyList(), 10, cursor = FakeRepoService.INVALID_CURSOR)

        assertContains(result.items, commit1)
        assertContains(result.items, commit2)
        assertContains(result.items, commit3)
        assertNull(result.exception, "No exception expected after successful retry")
    }

    private fun createCommitSearcher(
        repoService: RepoService = fakeRepoService
    ) = CommitSearcher(
        repoService = repoService,
        cutOffDate = Clock.System.now().minus(100000.days)
    )

    private class FakeCommitFilter(
        val commitsToValidate: List<Commit>,
        val errorCommits: List<Commit> = emptyList()
    ) : CommitFilter() {
        override suspend fun validate(commit: Commit): Boolean {
            if (errorCommits.contains(commit)) throw IllegalStateException("Error")
            return commitsToValidate.contains(commit)
        }

        override fun toString(): String = "FakeCommitFilter(commitsToValidate=$commitsToValidate)"
    }
}
