package org.jetbrains.research.benchmark.assistant.testutils

import org.jetbrains.research.benchmark.assistant.vcs.issue.Issue
import org.jetbrains.research.benchmark.assistant.vcs.issue.IssueService

/**
 * Fake implementation of IssueService for testing.
 */
class FakeIssueService(
    private val alwaysThrow: Boolean = false
) : IssueService {

    private val issues = mutableMapOf<FakeIssueId, Issue>()

    override suspend fun getIssue(
        owner: String,
        name: String,
        issueId: String,
    ): Issue {
        if (alwaysThrow) {
            throw RuntimeException("Failed to fetch issue")
        }
        return issues.getValue(FakeIssueId(owner, name, issueId))
    }

    override fun extractResolvingIssueReferences(text: String): Set<String> = emptySet()

    override suspend fun issueExists(owner: String, repo: String, issueId: String): Boolean {
        return issues.contains(FakeIssueId(owner, repo, issueId))
    }

    fun addIssue(issueId: FakeIssueId, issue: Issue) {
        issues[issueId] = issue
    }
}

data class FakeIssueId(
    val owner: String,
    val name: String,
    val issueId: String,
)
