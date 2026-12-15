package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.issue.IssueService


class IssueResolvingCommitFilter(
    val issueService: IssueService
) : CommitFilter() {

    override suspend fun validate(commit: Commit): Boolean {
        val existingReferences = issueService.extractExistingResolvingIssueReferences(
            commit.message,
            commit.repoOwner,
            commit.repoName
        )

        if (existingReferences.isNotEmpty()) return true

        commit.logger.debug { "Commit ${commit.sha} does not resolve any issue" }
        return false
    }
}
