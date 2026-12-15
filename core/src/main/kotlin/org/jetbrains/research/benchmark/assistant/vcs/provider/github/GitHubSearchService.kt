package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchCursor
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.query.GraphQLQuery
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubSearchResponse
import org.jetbrains.research.benchmark.assistant.vcs.search.SearchService
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.StarCountFilter
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.starsQualifierCappedAt
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.toDomainRepository

/**
 * @param executeSearch executes a rendered GraphQL search query and returns the parsed response.
 *                      Injectable so tests can drive the pagination/windowing logic without hitting GitHub.
 */
internal class GitHubSearchService(
    private val executeSearch: suspend (query: String) -> GitHubSearchResponse = { graphqlRequest(it) },
) : SearchService {

    private val logger = LoggerFactory.create(GitHubSearchService::class)

    /**
     * GitHub's search API returns at most [GITHUB_SEARCH_RESULT_LIMIT] (1000) results per query. To go
     * beyond that, we read the stars-desc ordering in "windows": each window is one query capped by an
     * upper star bound. When a window hits the 1000 cap, we open the next one capped at the star count
     * of the last repo we saw, and so on down the ordering.
     */
    override fun searchRepositories(
        filters: List<RepositoryFilter>,
        cursor: SearchCursor,
    ): Flow<Pair<Repository, SearchCursor>> = flow {
        val starFilter = filters.filterIsInstance<StarCountFilter>().firstOrNull()
        val otherFilters = filters.filterNot { it is StarCountFilter }.mapNotNull { it.getGraphQLFilter() }

        // Our current reading position. These advance page-by-page; opening a new window resets the
        // cursor (back to the top of the narrower star range) and lowers maxStars.
        var maxStars = cursor.maxStars       // upper star bound of the current window (null = unbounded)
        var pageCursor = cursor.pageCursor   // GitHub page cursor within the current window (null = first page)
        var skipUpTo = cursor.index          // last already-emitted index on this page, for resuming (-1 = none)

        while (true) {
            val page = executeSearch(query(starFilter, otherFilters, maxStars, pageCursor)).data.search

            page.nodes.forEachIndexed { index, node ->
                if (index > skipUpTo) emit(node.toDomainRepository() to SearchCursor(pageCursor, index, maxStars))
            }
            skipUpTo = -1

            // Same window, more pages: advance to the next page and keep going.
            if (page.pageInfo.hasNextPage) {
                pageCursor = page.pageInfo.endCursor
                continue
            }

            // Window done. If it returned every matching repo, the whole search is finished.
            if (page.repositoryCount <= GITHUB_SEARCH_RESULT_LIMIT) {
                logger.info { "Repository search exhausted: the last star window (maxStars=${maxStars ?: "unbounded"}) returned all ${page.repositoryCount} remaining repositories." }
                break
            }

            // The window hit the 1000 cap. Open the next one capped at the last repo's star count. Stop
            // if we can't lower the bound (>1000 repos share that exact count), to avoid looping forever.
            val nextMaxStars = page.nodes.lastOrNull()?.stargazerCount
            if (nextMaxStars == null || nextMaxStars == maxStars) {
                logger.info { "Repository search stopped: cannot lower the star window below maxStars=$maxStars (more than $GITHUB_SEARCH_RESULT_LIMIT repositories share this star count)." }
                break
            }
            maxStars = nextMaxStars
            pageCursor = null
        }
    }

    /** Builds the search query, merging the configured star bounds with the window bound into one `stars:` qualifier. */
    private fun query(
        starFilter: StarCountFilter?,
        otherFilters: List<Pair<String, String>>,
        maxStars: Int?,
        afterCursor: String?,
    ): String {
        val graphQLFilters = otherFilters + listOfNotNull(starFilter.starsQualifierCappedAt(maxStars))
        return GraphQLQuery.searchRepositories(filters = graphQLFilters, afterCursor = afterCursor)
    }

    private companion object {
        /** GitHub's search API never returns more than this many results for a single query. */
        const val GITHUB_SEARCH_RESULT_LIMIT = 1000
    }
}