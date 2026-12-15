package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter

class IsArchivedFilter: RepositoryFilter() {

    override suspend fun validate(repo: Repository): Boolean {
        return !repo.isArchived.also {
            if (it) {
                logger.debug { "Repository ${repo.owner}/${repo.name} is archived" }
            }
        }
    }
}