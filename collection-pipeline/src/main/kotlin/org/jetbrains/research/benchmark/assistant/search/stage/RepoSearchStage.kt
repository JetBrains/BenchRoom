package org.jetbrains.research.benchmark.assistant.search.stage

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import org.jetbrains.research.benchmark.assistant.search.RepoSearcher
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.statistics.SearchStatsCollector
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchCursor
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.SearchService
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter

class RepoSearchStage(
    val searchService: SearchService,
    val filters: List<RepositoryFilter>,
    storage: SearchStorage,
    statsCollector: SearchStatsCollector,
) : SearchStage<Unit, Repository>(storage, statsCollector) {
    override val inputSlot: StageDataSlot? = null
    override val inputItemSerializer: KSerializer<Unit> = Unit.serializer()
    override val output = SlotOutput(storage, StageDataSlot.REPOSITORIES, Repository.serializer())

    override suspend fun process(item: Unit?): ProcessResult<Repository> {
        require(item == null) { "Item should always be null when processing repository search stage" }
        logger.info { "Searching for repositories" }

        val cursorKey = "repo_search"
        val cursor = SearchCursor.load(LocalRunPaths.REPO_CURSOR, cursorKey) ?: SearchCursor.INITIAL

        val repoSearcher = RepoSearcher(searchService = searchService)
        val searchResult = repoSearcher.search(
            filters,
            numberOfProjectsToFind = 1,
            cursor = cursor,
            onFilterDecision = { id, itemId, accepted -> statsCollector.recordFilterDecision(stageId, id, itemId, accepted) },
        )

        SearchCursor.save(LocalRunPaths.REPO_CURSOR, cursorKey, searchResult.cursor)

        logger.info { "Finished searching for repositories. ${searchResult.items.size} new repositories found!" }
        return ProcessResult(searchResult.items, searchResult.exception)
    }
}
