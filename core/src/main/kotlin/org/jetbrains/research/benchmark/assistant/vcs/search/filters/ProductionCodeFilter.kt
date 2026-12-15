package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge

/**
 * Determines whether a repository contains production code.
 *
 * @property productionCodeDetector An AI as a Judge that determines whether a repository contains production code.
 */
class ProductionCodeFilter(
    val productionCodeDetector: AIJudge<Repository, Boolean>
) : RepositoryFilter() {
    override val isExpensive: Boolean = true

    override suspend fun validate(repo: Repository): Boolean =
        productionCodeDetector.evaluate(repo).also { isProductionCode ->
                if (!isProductionCode) {
                    logger.debug { "Repository ${repo.owner}/${repo.name} does not contain production code" }
                }
            }
}
