package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter
import kotlin.time.Instant

class HasRecentCommitFilter(
    val cutoffDate: Instant,
    val repoService: RepoService,
) : RepositoryFilter() {

    override suspend fun validate(repo: Repository): Boolean {
        if (!repoService.hasCommit(repo.owner, repo.name, cutoffDate)) {
            logger.debug { "Repository ${repo.owner}/${repo.name} has no commits after $cutoffDate" }
            return false
        }
        return true
    }
}