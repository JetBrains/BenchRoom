package org.jetbrains.research.benchmark.assistant.search

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.FakeSearchService
import org.jetbrains.research.benchmark.assistant.vcs.search.SearchService
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RepoSearcherTest {

    val repo1 = TestDataFactory.dummyRepository(name = "repo1")
    val repo2 = TestDataFactory.dummyRepository(name = "repo2")
    val repo3 = TestDataFactory.dummyRepository(name = "repo3")
    val repo4 = TestDataFactory.dummyRepository(name = "repo4")

    val fakeSearchService = FakeSearchService()
    val searcher = createRepoSearcher(fakeSearchService)

    @Test
    fun `search returns all repositories when no filters are applied`() = runTest {
        fakeSearchService.addRepositories(listOf(repo1, repo2, repo3))

        val result = searcher.search(emptyList(), 10)

        assertContainsRepo(result.items, repo1)
        assertContainsRepo(result.items, repo2)
        assertContainsRepo(result.items, repo3)
    }

    @Test
    fun `search returns only repositories that pass filters`() = runTest {
        fakeSearchService.addRepositories(listOf(repo1, repo2, repo3))
        val filters = listOf(FakeRepositoryFilter(listOf(repo1, repo2)))

        val result = searcher.search(filters, 10)

        assertContainsRepo(result.items, repo1)
        assertContainsRepo(result.items, repo2)
        assertFalse(result.items.any { it.name == repo3.name }, "Expected repo3 to be filtered out")
    }

    @Test
    fun `search caps number of repositories returned`() = runTest {
        fakeSearchService.addRepositories(listOf(repo1, repo2, repo3))
        val result = searcher.search(emptyList(), 1)
        assertEquals(1, result.items.size, "Expected only one repository to be returned")
    }

    @Test
    fun `search continues where it left off on same page`() = runTest {
        fakeSearchService.addRepositories(listOf(repo1, repo2, repo3))
        val result1 = searcher.search(emptyList(), 1)
        val result2 = searcher.search(emptyList(), 10, cursor = result1.cursor)

        assertEquals(1, result1.items.size, "Expected only one repository in first search")
        assertEquals(2, result2.items.size, "Expected two repositories in second search")
        assertFalse(
            result2.items.any { result1.items.contains(it) },
            "Expected second search to find new repositories"
        )
    }

    @Test
    fun `search continues where it left off on second page`() = runTest {
        val fakeSearchService = FakeSearchService(pageLimit = 2)
        val searcher = createRepoSearcher(fakeSearchService)

        fakeSearchService.addRepositories(listOf(repo1, repo2, repo3, repo4))
        val result1 = searcher.search(emptyList(), 3)
        val result2 = searcher.search(emptyList(), 10, cursor = result1.cursor)

        assertEquals(3, result1.items.size, "Expected only three repositories")
        assertEquals(1, result2.items.size, "Expected one repository in second search")
        assertFalse(
            result2.items.any { result1.items.contains(it) },
            "Expected second search to find new repositories"
        )
    }

    @Test
    fun `search retries from initial cursor when InvalidCursorException occurs`() = runTest {
        fakeSearchService.addRepositories(listOf(repo1, repo2, repo3))

        val result = searcher.search(emptyList(), 10, cursor = FakeSearchService.INVALID_CURSOR)

        assertContainsRepo(result.items, repo1)
        assertContainsRepo(result.items, repo2)
        assertContainsRepo(result.items, repo3)
        assertNull(result.exception, "No exception expected after successful retry")
    }

    @Test
    fun `search continues where it left off on page limit`() = runTest {
        val fakeSearchService = FakeSearchService(pageLimit = 2)
        val searcher = createRepoSearcher(fakeSearchService)

        fakeSearchService.addRepositories(listOf(repo1, repo2, repo3, repo4))
        val result1 = searcher.search(emptyList(), 2)
        val result2 = searcher.search(emptyList(), 10, cursor = result1.cursor)

        assertEquals(2, result1.items.size, "Expected only two repositories")
        assertEquals(2, result2.items.size, "Expected two repositories in second search")
        assertFalse(
            result2.items.any { r2 -> result1.items.any { r1 -> r1.name == r2.name } },
            "Expected second search to find new repositories"
        )
    }

    private fun createRepoSearcher(
        searchService: SearchService = fakeSearchService
    ) = RepoSearcher(searchService = searchService)

    private fun assertContainsRepo(repos: List<Repository>, expected: Repository) {
        assertTrue(
            repos.any { it.name == expected.name && it.owner == expected.owner },
            "Expected repository ${expected.owner}/${expected.name} in result"
        )
    }

    private class FakeRepositoryFilter(
        val reposToValidate: List<Repository>
    ) : RepositoryFilter() {
        override suspend fun validate(item: Repository): Boolean {
            return reposToValidate.any { it.name == item.name && it.owner == item.owner }
        }

        override fun toString(): String {
            return "FakeRepositoryFilter(reposToValidate=$reposToValidate)"
        }
    }
}
