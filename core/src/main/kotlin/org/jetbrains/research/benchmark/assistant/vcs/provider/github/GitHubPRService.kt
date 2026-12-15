package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.query.GraphQLQuery
import org.jetbrains.research.benchmark.assistant.util.PatchParser
import org.jetbrains.research.benchmark.assistant.vcs.common.Comment
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubPullRequestContextResponse
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubComment
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubPullRequestCommit
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRIdentifier
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequestExtended
import org.jetbrains.research.benchmark.assistant.vcs.pr.shaOrFallback
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubCommitPullRequest
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.toDomainPRExtended

internal class GitHubPRService(val token: String) : PRService {

    override suspend fun getPRContext(prId: PRIdentifier, ): PullRequestExtended {
        val response = graphqlRequest<GitHubPullRequestContextResponse>(
            GraphQLQuery.getPrContextQuery(
                owner = prId.repoOwner,
                name = prId.repoName,
                prNumber = prId.pullNumber
            )
        )
        val pullRequest = response.repository.pullRequest
        // Splitting commits into a separate request for token consumption improvement
        val prCommits = fetchPRCommits(prId.repoOwner, prId.repoName, prId.pullNumber) ?: emptyList()
        val baseCommit = resolveGitHubBase(pullRequest, prCommits.map { it.key() }, restLandedBaseLookup(prId))
            .shaOrFallback(pullRequest.baseRefOid, prId)

        return response.repository.toDomainPRExtended(prId.repoOwner, prId.repoName, baseCommit, prCommits)
    }

    private fun restLandedBaseLookup(prId: PRIdentifier) = RestLandedBaseLookup(
        fetchCommits = { path ->
            fetchJsonFromGitHub<List<GitHubPullRequestCommit>>(prId.repoOwner, prId.repoName, path, token)
        },
        fetchPullRequests = { path ->
            fetchJsonFromGitHub<List<GitHubCommitPullRequest>>(prId.repoOwner, prId.repoName, path, token)
        },
    )

    
    private suspend fun fetchPRCommits(owner: String, repo: String, prNumber: Int): List<GitHubPullRequestCommit>? =
        fetchJsonFromGitHub<List<GitHubPullRequestCommit>>(
            owner = owner,
            repo = repo,
            path = "pulls/$prNumber/commits",
            token = token
        )

    // Simple envelope for testing purposes
    private suspend fun fetchJsonComments(owner: String, repo: String, path: String): List<GitHubComment>? =
        fetchJsonFromGitHub<List<GitHubComment>>(owner = owner, repo = repo, path = path)

    override suspend fun getPRComments(prId: PRIdentifier): List<Comment> =
        fetchJsonComments(
            owner = prId.repoOwner,
            repo = prId.repoName,
            path = "issues/${prId.pullNumber}/comments",
        )?.filter(::isHumanComment)
            ?.map { it.toDomainComment() } ?: emptyList()

    override suspend fun getDiffs(prId: PRIdentifier): String {
        return fetchNonJsonFromGitHub<String>(
                owner = prId.repoOwner,
                repo = prId.repoName,
                path = "pulls/${prId.pullNumber}",
                host = GitHubHost.DIFF,
                token = token
            )
    }

    override suspend fun getFilePatches(prId: PRIdentifier): List<FilePatch> = PatchParser.parseFilePatches(getDiffs(prId))
}
