package org.jetbrains.research.benchmark.assistant.vcs.issue

import org.jetbrains.research.benchmark.assistant.common.util.InMemoryCache

class CachedIssueService(
    private val issueServiceDelegate: IssueService,
    private val cache: InMemoryCache = InMemoryCache()
) : IssueService {
    override suspend fun getIssue(
        owner: String,
        name: String,
        issueId: String
    ): Issue = cache.getOrPutSuspend(
        ::getIssue, owner, name, issueId
    ) {
        issueServiceDelegate.getIssue(owner, name, issueId)
    }

    override fun extractResolvingIssueReferences(text: String): Set<String> {
        return issueServiceDelegate.extractResolvingIssueReferences(text)
    }

    override suspend fun issueExists(
        owner: String,
        repo: String,
        issueId: String
    ): Boolean = cache.getOrPutSuspend(
        ::issueExists, owner, repo, issueId
    ) {
        issueServiceDelegate.issueExists(owner, repo, issueId)
    }
}