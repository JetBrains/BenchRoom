package org.jetbrains.research.benchmark.assistant.search

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest
import org.jetbrains.research.benchmark.assistant.vcs.pr.filters.PullRequestFilter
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

class PRSearcherTest {

    val pr1 = TestDataFactory.dummyPullRequest(number = 1)
    val pr2 = TestDataFactory.dummyPullRequest(number = 2)
    val pr3 = TestDataFactory.dummyPullRequest(number = 3)
    val pr4 = TestDataFactory.dummyPullRequest(number = 4)

    val fakeRepoService = FakeRepoService()
    val searcher = createPrSearcher(fakeRepoService)

    @Test
    fun `findValidPRs returns all prs when no filters are applied`() = runTest {
        fakeRepoService.addPrs(prList = listOf(pr1, pr2, pr3))

        val result = searcher.findValidPRs("owner", "repo", emptyList(), 10)

        assertContains(result.items, pr1)
        assertContains(result.items, pr2)
        assertContains(result.items, pr3)
    }

    @Test
    fun `findValidPRs returns only prs that pass filters`() = runTest {
        fakeRepoService.addPrs(prList = listOf(pr1, pr2, pr3))
        val filters = listOf(FakePRFilter(listOf(pr1, pr2)))

        val result = searcher.findValidPRs("owner", "repo", filters, 10)

        assertContains(result.items, pr1)
        assertContains(result.items, pr2)
        assertFalse(result.items.contains(pr3), "Expected pr3 to be filtered out")
    }

    @Test
    fun `findValidPRs findValidPRs caps number of prs returned`() = runTest {
        fakeRepoService.addPrs(prList = listOf(pr1, pr2, pr3))
        val result = searcher.findValidPRs("owner", "repo", emptyList(), 1)
        assertEquals(1, result.items.size, "Expected only one pr to be returned")
    }

    @Test
    fun `findValidPRs continues where it left off on same page`() = runTest {
        fakeRepoService.addPrs(prList = listOf(pr1, pr2, pr3))
        val result1 = searcher.findValidPRs("owner", "repo", emptyList(), 1)
        val result2 = searcher.findValidPRs("owner", "repo", emptyList(), 10, cursor = result1.cursor)

        assertEquals(1, result1.items.size, "Expected only one pr to be returned in first search")
        assertEquals(2, result2.items.size, "Expected two prs to be returned in second search")
        assertFalse(result2.items.any { result1.items.contains(it) }, "Expected second search to find new PRs")
    }

    @Test
    fun `findValidPRs continues where it left off on second page`() = runTest {
        val fakeRepoService = FakeRepoService(pageLimit = 2)
        val searcher = createPrSearcher(fakeRepoService)

        fakeRepoService.addPrs(prList = listOf(pr1, pr2, pr3, pr4))
        val result1 = searcher.findValidPRs("owner", "repo", emptyList(), 3)
        val result2 = searcher.findValidPRs("owner", "repo", emptyList(), 10, cursor = result1.cursor)

        assertEquals(3, result1.items.size, "Expected only three prs to be returned")
        assertEquals(1, result2.items.size, "Expected one pr to be returned in second search")
        assertFalse(result2.items.any { result1.items.contains(it) }, "Expected second search to find new PRs")
    }

    @Test
    fun `findValidPRs continues where it left off on page limit`() = runTest {
        val fakeRepoService = FakeRepoService(pageLimit = 2)
        val searcher = createPrSearcher(fakeRepoService)

        fakeRepoService.addPrs(prList = listOf(pr1, pr2, pr3, pr4))
        val result1 = searcher.findValidPRs("owner", "repo", emptyList(), 2)
        val result2 = searcher.findValidPRs("owner", "repo", emptyList(), 10, cursor = result1.cursor)

        assertEquals(2, result1.items.size, "Expected only two prs to be returned")
        assertEquals(2, result2.items.size, "Expected two prs to be returned in second search")
        assertFalse(result2.items.any { result1.items.contains(it) }, "Expected second search to find new PRs")
    }

    @Test
    fun `findValidPRs includes error message when error occurs`() = runTest {
        val errorMessage = "Test error"
        fakeRepoService.setPRError(error = Exception(errorMessage))

        val result = searcher.findValidPRs("owner", "repo", emptyList(), 10)

        assertNotNull(result.exception, "Expected an exception in the result")
        assertTrue(result.exception.message?.contains(errorMessage) == true, "Expected exception message to contain the error")
    }

    @Test
    fun `findValidPRs retries from initial cursor when InvalidCursorException occurs`() = runTest {
        fakeRepoService.addPrs(prList = listOf(pr1, pr2, pr3))

        val result = searcher.findValidPRs("owner", "repo", emptyList(), 10, cursor = FakeRepoService.INVALID_CURSOR)

        assertContains(result.items, pr1)
        assertContains(result.items, pr2)
        assertContains(result.items, pr3)
        assertNull(result.exception, "No exception expected after successful retry")
    }

    private fun createPrSearcher(
        repoService: RepoService = fakeRepoService
    ) = PRSearcher(
        repoService = repoService,
        cutOffDate = Clock.System.now().minus(100000.days)
    )

    private class FakePRFilter(
        val prsToValidate: List<PullRequest>,
        val errorPrs: List<PullRequest> = emptyList()
    ): PullRequestFilter() {
        override suspend fun validate(item: PullRequest): Boolean {
            if (errorPrs.contains(item)) throw IllegalStateException("Error")
            return prsToValidate.contains(item)
        }

        override fun toString(): String {
            return "FakePRFilter(prsToValidate=$prsToValidate)"
        }

    }
}
