package org.jetbrains.research.benchmark.assistant.search

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.coroutineScope
import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.tools.search.common.ConcurrentSearch
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchCursor
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchResult
import org.jetbrains.research.benchmark.assistant.vcs.passesFilters
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest
import org.jetbrains.research.benchmark.assistant.vcs.pr.filters.PullRequestFilter
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService

class PRSearcher(
    val repoService: RepoService,
    val cutOffDate: Instant
) {
    val logger = LoggerFactory.create(PRSearcher::class)

    suspend fun findValidPRs(
        repoOwner: String,
        repoName: String,
        filters: List<PullRequestFilter>,
        maximumNumberOfPRsToFind: Int,
        cursor: SearchCursor = SearchCursor.INITIAL,
        onFilterDecision: ((filterId: String, itemId: String, accepted: Boolean) -> Unit)? = null,
    ): SearchResult<PullRequest> = coroutineScope {
        val search = ConcurrentSearch(
            itemFlowProvider = { cursor ->
                repoService.listMergedPRs(
                    owner = repoOwner,
                    repo = repoName,
                    cutoffDate = cutOffDate,
                    cursor = cursor,
                )
            },
            itemPassesFilters = { item, flt ->
                val pr = item.first
                passesFilters(pr, flt) { filterId, accepted ->
                    onFilterDecision?.invoke(filterId, pr.id, accepted)
                }
            },
            onItemAccepted = { item -> logger.debug { "PR ${item.first.number} passes filters" } },
            progressLabel = "Pull Requests",
            extractSearchCursor = { item -> item.second },
            stopWhenAcceptedCountReaches = maximumNumberOfPRsToFind,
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
