package org.jetbrains.research.benchmark.assistant.vcs.issue


interface IssueService {
    suspend fun getIssue(
        owner: String,
        name: String,
        issueId: String,
    ): Issue

    fun extractResolvingIssueReferences(text: String): Set<String>

    suspend fun issueExists(owner: String, repo: String, issueId: String): Boolean

    suspend fun extractExistingResolvingIssueReferences(text: String, owner: String, repo: String): Set<String> {
        val references = extractResolvingIssueReferences(text)
        return references.filter { issueExists(owner, repo, it) }.toSet()
    }
}