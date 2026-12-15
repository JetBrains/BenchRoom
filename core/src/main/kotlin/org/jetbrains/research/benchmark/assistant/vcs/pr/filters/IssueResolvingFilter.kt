package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import org.jetbrains.research.benchmark.assistant.vcs.issue.IssueService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest

/**
 * Filters pull requests to ensure they resolve at least one issue.
 *
 * This filter evaluates whether a pull request contains references to closing issues
 * using the `resolvesIssue` property of the provided `PullRequest` object.
 */
class IssueResolvingFilter(val issueService: IssueService, val prService: PRService) : PullRequestFilter() {


    override suspend fun validate(pr: PullRequest): Boolean {
        if (pr.closingIssuesReferences > 0) return true

        val combinedText = (listOf(pr.title, pr.body) + pr.commits.map { it.message }).joinToString("\n")
        val existingIssues = issueService.extractExistingResolvingIssueReferences(combinedText, pr.owner, pr.repo)

        if (existingIssues.isNotEmpty()) return true

        pr.logger.debug { "PR ${pr.number} does not resolve any issue" }
        return false
    }



}