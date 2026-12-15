package org.jetbrains.research.benchmark.assistant.vcs.provider.github

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.time.Instant
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.util.PatchParser
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubCompareResponse
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubCommitPullRequestResponse
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.response.GitHubSearchCommitsResponse
import java.net.URLEncoder
import java.nio.charset.StandardCharsets


internal class GitHubCommitService(
    val token: String
) : CommitService {
    override suspend fun getFilePatches(commit: Commit): List<FilePatch> = PatchParser.parseFilePatches(getDiffs(commit))

    override suspend fun getDiffs(commit: Commit): String {
        return fetchNonJsonFromGitHub<String>(
            owner = commit.repoOwner,
            repo = commit.repoName,
            path = "commits/${commit.sha}",
            host = GitHubHost.DIFF,
            token = token
        )
    }

    override suspend fun isInBranch(
        commit: Commit,
        branch: String
    ): Boolean {
        val response = fetchJsonFromGitHub<GitHubCompareResponse>(
            owner = commit.repoOwner,
            repo = commit.repoName,
            path = "compare/$branch...${commit.sha}",
            token = token
        )

        // Commit is in branch if status is "identical" or "behind"
        // "ahead" means the commit is not in the branch history
        return response?.let { it.status == "identical" || it.status == "behind" } ?: false
    }

    override suspend fun getCommits(owner: String, repo: String, query: String): List<Commit> {
        val q = "repo:$owner/$repo $query"
        val encodedQ = withContext(Dispatchers.IO) {
            URLEncoder.encode(q, StandardCharsets.UTF_8.toString())
        }
        val response = fetchSearchFromGitHub<GitHubSearchCommitsResponse>(
            owner = owner,
            repo = repo,
            path = "commits?q=$encodedQ",
            token = token
        )
        return response?.items?.filter { it.commit.message.contains(query) }?.map {
            Commit(
                repoOwner = owner,
                repoName = repo,
                sha = it.sha,
                message = it.commit.message,
                committedDate = Instant.parse(it.commit.committer.date),
                parentHashes = it.parents.map { it.sha }
            )
        } ?: emptyList()
    }

    override suspend fun getPullRequestsNumbers(commit: Commit): List<Int> {
        val response = fetchJsonFromGitHub<List<GitHubCommitPullRequestResponse>>(
            owner = commit.repoOwner,
            repo = commit.repoName,
            path = "commits/${commit.sha}/pulls",
            token = token
        )
        return response?.map { it.number } ?: emptyList()
    }
}