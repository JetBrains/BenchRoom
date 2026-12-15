package org.jetbrains.research.benchmark.assistant.search.stage

import kotlinx.serialization.KSerializer
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.statistics.SearchStatsCollector
import org.jetbrains.research.benchmark.assistant.tasks.DatasetMembership
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRIdentifier
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest
import org.jetbrains.research.benchmark.assistant.vcs.pr.toPullRequest
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.tasks.builder.taskInstanceId

class SpecificPRSearchStage(
    val prService: PRService,
    val prNumbers: List<Int>,
    storage: SearchStorage,
    private val dataset: DatasetMembership,
    statsCollector: SearchStatsCollector,
) : SearchStage<Repository, PullRequest>(storage, statsCollector) {
    override val inputSlot: StageDataSlot = StageDataSlot.REPOSITORIES
    override val inputItemSerializer: KSerializer<Repository> = Repository.serializer()
    override val output = SlotOutput(storage, StageDataSlot.PRS, PullRequest.serializer())

    override suspend fun process(repository: Repository?): ProcessResult<PullRequest> {
        require(repository != null) { "Cannot perform PR search without a repository" }
        logger.info { "Fetching specific PRs in repository ${repository.name}" }

        val pullRequests = prNumbers.mapNotNull { prNumber ->
            logger.info { "Fetching PR number: $prNumber" }
            runCatching {
                prService.getPRContext(PRIdentifier(repository.owner, repository.name, prNumber)).toPullRequest()
            }.getOrElse { e ->
                if (e is CredentialRejectedException) throw e
                logger.error { "Failed to fetch PR $prNumber in ${repository.name}: ${e.message}" }
                null
            }
        }.filter { pr ->
            !dataset.containsTask(pr.taskInstanceId)
        }

        logger.info { "Finished fetching PRs in repository ${repository.name}. ${pullRequests.size} PRs found!" }
        return ProcessResult(pullRequests, null)
    }
}
