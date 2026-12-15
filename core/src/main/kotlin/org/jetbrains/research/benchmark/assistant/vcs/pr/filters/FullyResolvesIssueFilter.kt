package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService
import org.jetbrains.research.benchmark.assistant.vcs.issue.IssueService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest


/**
 * Extension function to determine whether a commit relates to the given PR.
 * Checks if the list of related PRs (API-based information) contains a given PR number.
 * In the case of multiple related PRs found, match with at least one considered enough to pass.
 */
private suspend fun Commit.relateToPR(
    prNumber: Int,
    commitService: CommitService
): Boolean {
    val associatedPRs = commitService.getPullRequestsNumbers(this)
    return associatedPRs.any { it == prNumber }
}

class FullyResolvesIssueFilter(val issueService: IssueService, val commitService: CommitService) : PullRequestFilter() {
    override suspend fun validate(pr: PullRequest): Boolean {
        val combinedText = (listOf(pr.title, pr.body) + pr.commits.map { it.message }).joinToString("\n")
        val resolvedIssues = issueService.extractExistingResolvingIssueReferences(combinedText, pr.owner, pr.repo)

        for (issue in resolvedIssues) {
            // Getting all the commits mentioning the issue name
            val relatedCommits = commitService.getCommits(pr.owner, pr.repo, issue)
            val prCommitShaSet = pr.commits.map { it.sha }.toSet()

            val commitsNotInPR = relatedCommits.filter { it.sha !in prCommitShaSet }

            if (commitsNotInPR.any { commit -> !commit.relateToPR(pr.number, commitService) }) {
                pr.logger.debug { "Rejected: PR ${pr.number} does not fully resolve issue $issue" }
                return false
            }
        }
        return true
    }
}