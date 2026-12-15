package org.jetbrains.research.benchmark.assistant.vcs.search.repository

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.SearchFilter
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.metadata.ProjectMetadataProvider
import org.jetbrains.research.benchmark.assistant.vcs.repository.metadata.findMatchingProjectMetadataProvider


abstract class RepositoryFilter : SearchFilter<Repository>() {

    val logger = LoggerFactory.create(RepositoryFilter::class)
    /**
     * Returns a filter to be used in a graphql query. For example, language:Java
     *
     * @returns The property and value to search by as a Pair Object
     */
    open fun getGraphQLFilter(): Pair<String, String>? = null

    internal suspend fun RepositoryFilter.resolveProjectMetadata(
        repo: Repository,
        repoService: RepoService,
    ): ProjectMetadataProvider? {
        val provider = findMatchingProjectMetadataProvider(
            owner = repo.owner,
            name = repo.name,
            commitSha = repo.defaultBranchRef.head,
            repoService = repoService,
        )
        if (provider == null) {
            logger.debug { "No build system found for ${repo.owner}/${repo.name} in commit ${repo.defaultBranchRef.head}" }
        }
        return provider
    }

}
