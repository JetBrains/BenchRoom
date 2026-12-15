package org.jetbrains.research.benchmark.assistant.search

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.coroutineScope
import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.tools.search.common.ConcurrentSearch
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchCursor
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchResult
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.filters.CommitFilter
import org.jetbrains.research.benchmark.assistant.vcs.passesFilters
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService

class CommitSearcher(
    val repoService: RepoService,
    val cutOffDate: Instant
) {
    val logger = LoggerFactory.create(CommitSearcher::class)

    suspend fun findValidCommits(
        repoOwner: String,
        repoName: String,
        filters: List<CommitFilter>,
        maximumNumberOfCommitsToFind: Int,
        cursor: SearchCursor = SearchCursor.INITIAL,
        onFilterDecision: ((filterId: String, itemId: String, accepted: Boolean) -> Unit)? = null,
    ): SearchResult<Commit> = coroutineScope {
        val search = ConcurrentSearch(
            itemFlowProvider = { cursor ->
                repoService.listCommits(
                    owner = repoOwner,
                    repo = repoName,
                    cutoffDate = cutOffDate,
                    cursor = cursor,
                )
            },
            itemPassesFilters = { item, flt ->
                val commit = item.first
                passesFilters(commit, flt) { filterId, accepted ->
                    onFilterDecision?.invoke(filterId, commit.id, accepted)
                }
            },
            onItemAccepted = { item -> logger.debug { "Commit ${item.first.sha} passes filters" } },
            progressLabel = "Commits",
            extractSearchCursor = { item -> item.second },
            stopWhenAcceptedCountReaches = maximumNumberOfCommitsToFind,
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
