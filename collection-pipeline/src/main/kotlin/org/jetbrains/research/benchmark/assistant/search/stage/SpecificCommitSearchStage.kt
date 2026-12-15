package org.jetbrains.research.benchmark.assistant.search.stage

import kotlinx.serialization.KSerializer
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.statistics.SearchStatsCollector
import org.jetbrains.research.benchmark.assistant.tasks.DatasetMembership
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.tasks.builder.taskInstanceId

class SpecificCommitSearchStage(
    val commitService: CommitService,
    val commitHashes: List<String>,
    storage: SearchStorage,
    private val dataset: DatasetMembership,
    statsCollector: SearchStatsCollector,
) : SearchStage<Repository, Commit>(storage, statsCollector) {
    override val inputSlot: StageDataSlot = StageDataSlot.REPOSITORIES

    override val inputItemSerializer: KSerializer<Repository> = Repository.serializer()
    override val output = SlotOutput(storage, StageDataSlot.COMMITS, Commit.serializer())

    override suspend fun process(repository: Repository?): ProcessResult<Commit> {
        require(repository != null) { "Cannot perform commit search without a repository" }
        logger.info { "Fetching specific commits in repository ${repository.name}" }

        val commits = commitHashes.flatMap { hash ->
            logger.debug { "Fetching commit hash: $hash" }
            // getCommits is a text search: it also returns commits whose message mentions the hash (cherry-picks, reverts)
            commitService.getCommits(repository.owner, repository.name, hash).filter { it.sha.startsWith(hash) }
        }.filter { commit ->
            !dataset.containsTask(commit.taskInstanceId)
        }

        logger.info { "Finished fetching commits in repository ${repository.name}. ${commits.size} commits found!" }
        return ProcessResult(commits, null)
    }
}
