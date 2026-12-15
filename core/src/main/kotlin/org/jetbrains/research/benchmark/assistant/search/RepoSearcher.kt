package org.jetbrains.research.benchmark.assistant.search

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.coroutineScope
import org.jetbrains.research.benchmark.assistant.tools.search.common.ConcurrentSearch
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchCursor
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchResult
import org.jetbrains.research.benchmark.assistant.vcs.passesFilters
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.SearchService
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter

class RepoSearcher(
    private val searchService: SearchService,
) {
    val logger = LoggerFactory.create(RepoSearcher::class)

    suspend fun search(
        filters: List<RepositoryFilter>,
        numberOfProjectsToFind: Int,
        cursor: SearchCursor = SearchCursor.INITIAL,
        onFilterDecision: ((filterId: String, itemId: String, accepted: Boolean) -> Unit)? = null,
    ): SearchResult<Repository> = coroutineScope {
        val search = ConcurrentSearch(
            itemFlowProvider = { cursor -> searchService.searchRepositories(filters, cursor) },
            itemPassesFilters = { item, flt ->
                val repo = item.first
                passesFilters(repo, flt) { filterId, accepted ->
                    onFilterDecision?.invoke(filterId, repo.id, accepted)
                }
            },
            onItemAccepted = { item -> logger.debug { "Project ${item.first.url} passes filters" } },
            progressLabel = "Projects",
            extractSearchCursor = { item -> item.second },
            stopWhenAcceptedCountReaches = numberOfProjectsToFind,
            startingCursor = cursor,
            filters = filters,
        )
        val result = search.execute()
        return@coroutineScope SearchResult(
            result.items.map { it.first },
            result.cursor,
            result.exception,
            result.unfinished.map { it.first },
        )
    }
}
