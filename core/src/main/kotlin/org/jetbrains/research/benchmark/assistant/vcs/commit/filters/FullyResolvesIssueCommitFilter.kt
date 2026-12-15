package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService
import org.jetbrains.research.benchmark.assistant.vcs.issue.IssueService

class FullyResolvesIssueCommitFilter(val issueService: IssueService, val commitService: CommitService) : CommitFilter() {
    override suspend fun validate(commit: Commit): Boolean {
        val resolvedIssues = issueService.extractExistingResolvingIssueReferences(commit.message, commit.repoOwner, commit.repoName)

        for (issue in resolvedIssues) {
            val commitsResolvingIssue = commitService.getCommits(commit.repoOwner, commit.repoName, issue)

            if (commitsResolvingIssue.any { it.sha != commit.sha }) {
                commit.logger.debug { "Rejected: Commit ${commit.sha} does not fully resolve issue $issue" }
                return false
            }
        }
        return true
    }
}
