package org.jetbrains.research.benchmark.assistant.search.stage

import kotlin.time.Instant
import kotlinx.serialization.KSerializer
import org.jetbrains.research.benchmark.assistant.search.PRSearcher
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.statistics.SearchStatsCollector
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchCursor
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest
import org.jetbrains.research.benchmark.assistant.vcs.pr.filters.PullRequestFilter
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository

class PRSearchStage(
    val repoService: RepoService,
    val filters: List<PullRequestFilter>,
    val cutOffDate: Instant,
    val maximumNumberOfPRsToFind: Int,
    storage: SearchStorage,
    statsCollector: SearchStatsCollector,
): SearchStage<Repository, PullRequest>(storage, statsCollector) {
    override val inputSlot: StageDataSlot = StageDataSlot.REPOSITORIES
    override val inputItemSerializer: KSerializer<Repository> = Repository.serializer()
    override val output = SlotOutput(storage, StageDataSlot.PRS, PullRequest.serializer())

    override suspend fun process(repository: Repository?): ProcessResult<PullRequest> {
        require(repository != null) { "Cannot perform PR search without a repository" }
        logger.info { "Searching for PRs in repository ${repository.name}" }

        val cursorKey = "${repository.owner}/${repository.name}"
        val cursor = SearchCursor.load(LocalRunPaths.PR_CURSORS, cursorKey) ?: SearchCursor.INITIAL

        val searcher = PRSearcher(
            repoService = repoService,
            cutOffDate = cutOffDate,
        )
        val searchResult = searcher.findValidPRs(
            repoOwner = repository.owner,
            repoName = repository.name,
            filters = filters,
            maximumNumberOfPRsToFind = maximumNumberOfPRsToFind,
            cursor = cursor,
            onFilterDecision = { id, itemId, accepted -> statsCollector.recordFilterDecision(stageId, id, itemId, accepted) },
        )

        SearchCursor.save(LocalRunPaths.PR_CURSORS, cursorKey, searchResult.cursor)

        logger.info { "Finished searching for PRs in repository ${repository.name}. ${searchResult.items.size} PRs found!" }
        return ProcessResult(searchResult.items, searchResult.exception)
    }
}
