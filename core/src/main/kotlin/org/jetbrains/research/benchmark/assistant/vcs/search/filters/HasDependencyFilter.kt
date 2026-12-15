package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter

class HasDependencyFilter(
    val hasAllDependencies: List<String>,
    val hasAtLeastOneDependencies: List<String>,
    val repoService: RepoService,
) : RepositoryFilter() {

    override val isExpensive: Boolean = true

    override suspend fun validate(repo: Repository): Boolean {
        if (hasAllDependencies.isEmpty() && hasAtLeastOneDependencies.isEmpty()) return true

        val provider = resolveProjectMetadata(repo, repoService) ?: return false

        val allPresent = hasAllDependencies.isEmpty() || hasAllDependencies.all { provider.hasDependency(it) }
        val anyPresent = hasAtLeastOneDependencies.isEmpty() || hasAtLeastOneDependencies.any { provider.hasDependency(it) }

        if (!allPresent) {
            logger.debug { "Repository ${repo.owner}/${repo.name} is missing a required dependency from $hasAllDependencies" }
        }
        if (!anyPresent) {
            logger.debug { "Repository ${repo.owner}/${repo.name} has none of the dependencies from $hasAtLeastOneDependencies" }
        }

        return allPresent && anyPresent
    }
}
