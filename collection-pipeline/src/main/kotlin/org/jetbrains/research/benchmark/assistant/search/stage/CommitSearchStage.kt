package org.jetbrains.research.benchmark.assistant.search.stage

import kotlin.time.Instant
import kotlinx.serialization.KSerializer
import org.jetbrains.research.benchmark.assistant.search.CommitSearcher
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.statistics.SearchStatsCollector
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchCursor
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.filters.CommitFilter
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository

class CommitSearchStage(
    val repoService: RepoService,
    val filters: List<CommitFilter>,
    val cutOffDate: Instant,
    val maximumNumberOfCommitsToFind: Int,
    storage: SearchStorage,
    statsCollector: SearchStatsCollector,
) : SearchStage<Repository, Commit>(storage, statsCollector) {
    override val inputSlot: StageDataSlot = StageDataSlot.REPOSITORIES

    override val inputItemSerializer: KSerializer<Repository> = Repository.serializer()
    override val output = SlotOutput(storage, StageDataSlot.COMMITS, Commit.serializer())

    override suspend fun process(repository: Repository?): ProcessResult<Commit> {
        require(repository != null) { "Cannot perform commit search without a repository" }
        logger.info { "Searching for commits in repository ${repository.name}" }

        val cursorKey = "${repository.owner}/${repository.name}"
        val cursor = SearchCursor.load(LocalRunPaths.COMMIT_CURSORS, cursorKey) ?: SearchCursor.INITIAL

        val searcher = CommitSearcher(
            repoService = repoService,
            cutOffDate = cutOffDate,
        )
        val searchResult = searcher.findValidCommits(
            repoOwner = repository.owner,
            repoName = repository.name,
            filters = filters,
            maximumNumberOfCommitsToFind = maximumNumberOfCommitsToFind,
            cursor = cursor,
            onFilterDecision = { id, itemId, accepted -> statsCollector.recordFilterDecision(stageId, id, itemId, accepted) },
        )

        SearchCursor.save(LocalRunPaths.COMMIT_CURSORS, cursorKey, searchResult.cursor)

        logger.info { "Finished searching for commits in repository ${repository.name}. ${searchResult.items.size} commits found!" }
        return ProcessResult(searchResult.items, searchResult.exception)
    }
}
