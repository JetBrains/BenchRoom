package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter
import kotlin.time.Instant

/**
 * Filter that checks if a repository has any merged pull requests that resolve issues
 * and were created after a given cutoff date.
 *
 * @param cutoffDate The date after which merged issue-resolving pull requests should be checked.
 * @param repoService The repository service to use for checking pull requests.
 */
class HasRecentIssueResolvingMergedPRFilter(
    val cutoffDate: Instant,
    val repoService: RepoService,
) : RepositoryFilter() {

    override suspend fun validate(repo: Repository): Boolean =
        repoService.hasMergedIssueResolvingPR(
            owner = repo.owner,
            repo = repo.name,
            baseBranch = repo.defaultBranchRef.ref,
            cutoffDate = cutoffDate,
        ).also { hasIssuePRs ->
            if (!hasIssuePRs) {
                logger.debug { "Repository ${repo.owner}/${repo.name} has no merged PRs before $cutoffDate that resolve issues" }
            }
        }

    /**
     * Provides a string representation of the `IssueResolvingMergedPRCountFilter` class.
     * This fixed value avoids this filter to change the search ID
     *
     * @return The class name "IssueResolvingMergedPRCountFilter" as a string.
     */
    override fun toString(): String = "IssueResolvingMergedPRCountFilter"
}
