package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest


/**
 * A filter for validating pull requests based on the complexity
 * of the changes made in the pull request.
 *
 * The filter evaluates the number of changed files in a pull request.
 * Pull requests with more than maxFiles files changed are rejected.
 *
 */
class ComplexityFilter(val prService: PRService, val maxFiles: Int) : PullRequestFilter() {
    override val isExpensive: Boolean
        get() = true
    /**
     * Validates the pull request to check whether it satisfies the complexity rules.
     *
     * @param pr the pull request to validate.
     * @return `true` if the pull request passes the filter; `false` otherwise.
     */
    override suspend fun validate(pr: PullRequest): Boolean {
        val changedFiles = prService.getFilePatches(pr.identifier).size
        if (changedFiles > maxFiles) {
            pr.logger.debug { "PR ${pr.number} failed validation due to complexity: changedFiles=$changedFiles" }
            return false
        }
        return true
    }
}
