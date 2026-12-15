package org.jetbrains.research.benchmark.assistant.vcs.issue

import org.jetbrains.research.benchmark.assistant.IssueSystemId
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.GitHubIssueService
import org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack.YouTrackIssueService

class FakeIssueService(val provider: IssueSystemId = IssueSystemId.GITHUB) : IssueService {

    private val issues = mutableMapOf<FakeIssueId, Issue>()

    override suspend fun getIssue(
        owner: String,
        name: String,
        issueId: String,
    ): Issue {
        return issues.getValue(FakeIssueId(owner, name, issueId))
    }

    override fun extractResolvingIssueReferences(text: String): Set<String> {
        return if (provider == IssueSystemId.GITHUB)
            GitHubIssueService().extractResolvingIssueReferences(text)
        else
            YouTrackIssueService("https://youtrack.example.invalid").extractResolvingIssueReferences(text)
    }

    override suspend fun issueExists(owner: String, repo: String, issueId: String): Boolean {
        return issues.contains(FakeIssueId(owner, repo, issueId))
    }

    fun addIssue(issueId: FakeIssueId, issue: Issue = TestDataFactory.dummyIssue()) {
        issues[issueId] = issue
    }
}

data class FakeIssueId(
    val owner: String,
    val name: String,
    val issueId: String,
)
