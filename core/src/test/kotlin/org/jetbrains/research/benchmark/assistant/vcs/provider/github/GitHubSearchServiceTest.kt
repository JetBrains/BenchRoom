package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.tools.search.common.InvalidCursorException
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchCursor
import org.jetbrains.research.benchmark.assistant.vcs.repository.FakeRepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoVisibility
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubRepository
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubSearchResponse
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubPageInfo
import org.jetbrains.research.benchmark.assistant.vcs.search.filters.IsInternalFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.StarCountFilter
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GitHubSearchServiceTest {

    private val searchService = GitHubSearchService()

    @Test
    @Tag("external")
    fun `searchRepositories throws InvalidCursorException when cursor is invalid`() = runTest {
        val invalidCursor = SearchCursor("invalid_cursor_xyz", 0)
        assertThrows<InvalidCursorException> {
            searchService.searchRepositories(emptyList(), invalidCursor).toList()
        }
    }

    @Test
    @Tag("external")
    fun `searchRepositories with is internal filter returns only internal repositories`() = runTest {
        val totalRepos = 10
        val filter = IsInternalFilter(FakeRepoService(supportsGraphQL = true))

        val results = searchService.searchRepositories(listOf(filter), SearchCursor.INITIAL)
            .take(totalRepos)
            .toList()

        assertTrue(results.isNotEmpty(), "Expected internal repositories accessible to the configured token")
        results.forEach { (repo, _) ->
            assertEquals(
                RepoVisibility.INTERNAL,
                repo.visibility,
                "Repository ${repo.owner}/${repo.name} should have INTERNAL visibility"
            )
        }
    }

    @Test
    fun `searchRepositories pages past GitHub's 1000-result cap by lowering the star bound`() = runTest {
        // 1500 matching repos, each with a distinct star count (repo i has 1500 - i stars) so they sort
        // stars-desc into a stable order. GitHub only ever returns 1000 results per query, so the search
        // must open a second window bounded by the last repo's star count to reach the remaining ~500.
        val totalRepos = 1500
        val service = GitHubSearchService(executeSearch = FakeGitHubSearch(totalRepos)::execute)

        val results = service.searchRepositories(emptyList(), SearchCursor.INITIAL).toList()

        // A single query would have capped us at 1000; the windowing must surface every distinct repo.
        val distinctRepos = results.map { it.first.url }.toSet()
        assertEquals(totalRepos, distinctRepos.size, "expected to page past the 1000-result cap")
        assertTrue(results.size > GITHUB_SEARCH_RESULT_LIMIT, "expected more than 1000 emissions")

        // The 500 lowest-starred repos are only reachable in the second (star-bounded) window.
        val minStars = results.mapNotNull { it.first.stargazerCount }.min()
        assertEquals(1, minStars, "the least-starred repo lives beyond the first 1000")
    }

    @Test
    fun `searchRepositories resuming from the 1000-result boundary still advances into the next window`() = runTest {
        // Simulates resuming from a persisted cursor saved exactly at the first window's boundary
        // (the last page of the first 1000 results, fully consumed). Every node on that page is skipped
        // by the index filter, so the star bound for the next window must come from the page itself.
        val totalRepos = 1500
        val service = GitHubSearchService(executeSearch = FakeGitHubSearch(totalRepos)::execute)

        // pageCursor "900" + index 99 == the 1000th result; maxStars null == still the first window.
        val boundaryCursor = SearchCursor(pageCursor = "900", index = 99, maxStars = null)
        val results = service.searchRepositories(emptyList(), boundaryCursor).toList()

        val distinctRepos = results.map { it.first.url }.toSet()
        // The next window is bounded by the boundary repo's star count (the 1000th, 501 stars), so the
        // `stars:<=501` window surfaces the remaining 500 repos plus the boundary repo itself: 501 total.
        // The key point is that resuming advances past 1000 instead of stalling at the boundary.
        assertEquals(totalRepos - GITHUB_SEARCH_RESULT_LIMIT + 1, distinctRepos.size)
        assertEquals(1, results.mapNotNull { it.first.stargazerCount }.min())
    }

    @Test
    fun `searchRepositories with a min-stars filter merges the window bound into one qualifier and pages past the cap`() = runTest {
        // Regression test: the star-window bound used to be a second `stars:` qualifier next to the
        // filter's own `stars:` bound. GitHub silently ignores duplicate qualifiers, so every window
        // returned the same top-1000 and the search stalled at the cap. The configured min bound and
        // the window bound must collapse into a single `stars:min..max` range to actually descend.
        val totalRepos = 1500
        val minStars = 100
        val service = GitHubSearchService(executeSearch = FakeGitHubSearch(totalRepos)::execute)
        val filters = listOf(StarCountFilter(minStars, repoService = FakeRepoService(supportsGraphQL = true)))

        val results = service.searchRepositories(filters, SearchCursor.INITIAL).toList()

        val distinctRepos = results.map { it.first.url }.toSet()
        // Repos with >=100 stars match the filter (100..1500 = 1401 repos); all must be reached,
        // not just the first 1000 of the top window.
        assertEquals(totalRepos - minStars + 1, distinctRepos.size, "expected every repo at/above the min-stars bound")
        assertEquals(minStars, results.mapNotNull { it.first.stargazerCount }.min())
    }

    @Test
    fun `searchRepositories applies both min and max star bounds while paging past the cap`() = runTest {
        // A configured max bound must be honored throughout windowing: the window's dynamic upper
        // bound and the configured max collapse into a single `stars:min..max` qualifier (the tighter
        // of the two winning), so no window ever escapes the configured range.
        val totalRepos = 1500
        val service = GitHubSearchService(executeSearch = FakeGitHubSearch(totalRepos)::execute)
        val filters = listOf(StarCountFilter(minStars = 100, maxStars = 1300, repoService = FakeRepoService(supportsGraphQL = true)))

        val results = service.searchRepositories(filters, SearchCursor.INITIAL).toList()

        val stars = results.mapNotNull { it.first.stargazerCount }
        // 1201 repos match (100..1300 stars) — spans more than one window.
        assertEquals(1201, results.map { it.first.url }.toSet().size)
        assertEquals(100, stars.min())
        assertEquals(1300, stars.max())
    }

    private companion object {
        const val GITHUB_SEARCH_RESULT_LIMIT = 1000
    }
}

/**
 * Fake GitHub GraphQL search backend. Serves a fixed set of repos sorted by stars (descending),
 * enforcing GitHub's real constraints: at most [SINGLE_QUERY_CAP] results are reachable per query,
 * and results are further narrowed by any `stars:<=N` qualifier present in the query.
 */
private class FakeGitHubSearch(totalRepos: Int) {

    // repo i has (totalRepos - i) stars, so index order already matches stars-desc.
    private val repos: List<GitHubRepository> = (0 until totalRepos).map { i ->
        val stars = totalRepos - i
        GitHubRepository(
            name = "repo-$stars",
            owner = GitHubRepository.Owner("owner"),
            stargazerCount = stars,
            isArchived = false,
            url = "https://github.com/owner/repo-$stars",
            description = null,
            defaultBranchRef = GitHubRepository.DefaultBranchRef(name = "main", target = GitHubRepository.CommitTarget(oid = "sha-$stars")),
            visibility = RepoVisibility.entries[i / (totalRepos / RepoVisibility.entries.size)]
        )
    }

    fun execute(query: String): GitHubSearchResponse {
        val starBounds = starBounds(query)
        val pageSize = FIRST_REGEX.find(query)?.groupValues?.get(1)?.toInt() ?: 100
        val offset = AFTER_REGEX.find(query)?.groupValues?.get(1)?.toInt() ?: 0

        val window = repos.filter { it.stargazerCount in starBounds }
        // GitHub reports the true total but only lets you page through the first 1000.
        val reachable = window.take(SINGLE_QUERY_CAP)
        val pageNodes = reachable.drop(offset).take(pageSize)
        val nextOffset = offset + pageNodes.size
        val hasNextPage = nextOffset < reachable.size

        return GitHubSearchResponse(
            data = GitHubSearchResponse.Data(
                search = GitHubSearchResponse.Result(
                    pageInfo = GitHubPageInfo(
                        hasNextPage = hasNextPage,
                        endCursor = if (hasNextPage) nextOffset.toString() else null,
                    ),
                    repositoryCount = window.size,
                    nodes = pageNodes,
                )
            )
        )
    }

    /**
     * Resolves the effective star range of a query, reproducing GitHub's real semantics: a single
     * `stars:` qualifier (`>n`, `>=n`, `<=n` or `a..b`) is honored, but DUPLICATE `stars:` qualifiers
     * are silently ignored — a trap that stalls star-window pagination.
     */
    private fun starBounds(query: String): IntRange {
        val qualifier = STARS_REGEX.findAll(query).map { it.groupValues[1] }.toList().singleOrNull()
            ?: return 0..Int.MAX_VALUE
        GT_REGEX.matchEntire(qualifier)?.let { return (it.groupValues[1].toInt() + 1)..Int.MAX_VALUE }
        GTE_REGEX.matchEntire(qualifier)?.let { return it.groupValues[1].toInt()..Int.MAX_VALUE }
        LTE_REGEX.matchEntire(qualifier)?.let { return 0..it.groupValues[1].toInt() }
        RANGE_REGEX.matchEntire(qualifier)?.let { return it.groupValues[1].toInt()..it.groupValues[2].toInt() }
        error("Unsupported stars qualifier: $qualifier")
    }

    private companion object {
        const val SINGLE_QUERY_CAP = 1000
        val STARS_REGEX = Regex("""stars:(\S+)""")
        val FIRST_REGEX = Regex("""first:\s*(\d+)""")
        val AFTER_REGEX = Regex("""after:\s*"(\d+)"""")
        val GT_REGEX = Regex(""">(\d+)""")
        val GTE_REGEX = Regex(""">=(\d+)""")
        val LTE_REGEX = Regex("""<=(\d+)""")
        val RANGE_REGEX = Regex("""(\d+)\.\.(\d+)""")
    }
}
