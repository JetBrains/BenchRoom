package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter

/**
 * Keeps repositories whose build metadata declares one of [parentDependencies] as its parent.
 *
 * A parent dependency is a build-system-specific structural concept (currently only Maven's
 * `<parent>`); repositories built with a system that has no such notion are rejected. An empty
 * [parentDependencies] accepts every repository.
 */
class HasParentDependencyFilter(
    val parentDependencies: List<String>,
    val repoService: RepoService,
) : RepositoryFilter() {

    override val isExpensive: Boolean = true

    override suspend fun validate(repo: Repository): Boolean {
        val patterns = parentDependencies.filter { it.isNotBlank() }
        if (patterns.isEmpty()) return true

        val provider = resolveProjectMetadata(repo, repoService) ?: return false

        return try {
            val hasParent = patterns.any { provider.hasParentDependency(it) }
            if (!hasParent) {
                logger.debug { "Repository ${repo.owner}/${repo.name} has none of the parent dependencies from $patterns" }
            }
            hasParent
        } catch (e: UnsupportedOperationException) {
            logger.debug { "Parent dependency check not supported for ${repo.owner}/${repo.name} build system" }
            false
        }
    }
}
