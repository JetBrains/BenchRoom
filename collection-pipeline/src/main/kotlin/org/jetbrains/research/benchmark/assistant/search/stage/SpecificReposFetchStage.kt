package org.jetbrains.research.benchmark.assistant.search.stage

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RepositoryIdentifier
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.statistics.SearchStatsCollector
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository

class SpecificReposFetchStage(
    val repoService: RepoService,
    val repositories: List<RepositoryIdentifier>,
    storage: SearchStorage,
    statsCollector: SearchStatsCollector,
) : SearchStage<Unit, Repository>(storage, statsCollector) {
    override val inputSlot: StageDataSlot? = null
    override val inputItemSerializer: KSerializer<Unit> = Unit.serializer()
    override val output = SlotOutput(storage, StageDataSlot.REPOSITORIES, Repository.serializer())

    override suspend fun process(item: Unit?): ProcessResult<Repository> {
        require(item == null) { "Item should always be null when processing repository search stage" }
        logger.info { "Fetching specified repositories" }
        val foundRepositories = mutableListOf<Repository>()
        var lastException: Exception? = null

        for (repoId in repositories) {
            try {
                logger.info { "Fetching repository ${repoId.owner}/${repoId.name}" }
                val repository = repoService.getRepository(repoId.owner, repoId.name)
                foundRepositories.add(repository)
            } catch (e: CredentialRejectedException) {
                throw e
            } catch (e: Exception) {
                logger.error(e) { "Failed to fetch repository ${repoId.owner}/${repoId.name}" }
                lastException = e
            }
        }
        
        return ProcessResult(foundRepositories, lastException)
    }
}
