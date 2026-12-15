package org.jetbrains.research.benchmark.assistant.vcs.repository

import kotlinx.coroutines.flow.Flow
import org.jetbrains.research.benchmark.assistant.common.util.InMemoryCache
import org.jetbrains.research.benchmark.assistant.tools.search.common.SearchCursor
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest
import kotlin.time.Instant

class CachedRepoService(
    private val repoServiceDelegate: RepoService,
    private val cache: InMemoryCache = InMemoryCache(),
) : RepoService {

    override val supportsGraphQL: Boolean
        get() = repoServiceDelegate.supportsGraphQL

    override suspend fun hasCommit(
        owner: String,
        repo: String,
        cutoffDate: Instant
    ): Boolean = repoServiceDelegate.hasCommit(owner, repo, cutoffDate)

    override suspend fun hasMergedIssueResolvingPR(
        owner: String,
        repo: String,
        baseBranch: String,
        cutoffDate: Instant
    ): Boolean {
        return repoServiceDelegate.hasMergedIssueResolvingPR(owner, repo, baseBranch, cutoffDate)
    }

    override fun listMergedPRs(
        owner: String,
        repo: String,
        cutoffDate: Instant,
        cursor: SearchCursor,
    ): Flow<Pair<PullRequest, SearchCursor>> {
        return repoServiceDelegate.listMergedPRs(owner, repo, cutoffDate, cursor)
    }

    override suspend fun getFileContentAtCommit(
        owner: String,
        name: String,
        commitSha: String,
        filePath: String
    ): String? = cache.getOrPutSuspend(
        function = ::getFileContentAtCommit, owner, name, commitSha, filePath
    ) {
        repoServiceDelegate.getFileContentAtCommit(owner, name, commitSha, filePath)
    }

    override suspend fun getPathsRecursively(
        repoOwner: String,
        repoName: String,
        sha: String
    ): Set<String> = cache.getOrPutSuspend(
        function = ::getPathsRecursively, repoOwner, repoName, sha
    ) {
        repoServiceDelegate.getPathsRecursively(repoOwner, repoName, sha)
    }

    override fun listCommits(
        owner: String,
        repo: String,
        cutoffDate: Instant,
        cursor: SearchCursor,
    ): Flow<Pair<Commit, SearchCursor>> {
        return repoServiceDelegate.listCommits(owner, repo, cutoffDate, cursor)
    }

    override fun getURLs(owner: String, repo: String): RepoService.URLs = repoServiceDelegate.getURLs(owner, repo)

    override suspend fun getRepository(owner: String, repo: String): Repository =
        repoServiceDelegate.getRepository(owner, repo)

    override suspend fun findFilesMatchingPattern(repo: Repository, pattern: String): List<String> =
        repoServiceDelegate.findFilesMatchingPattern(repo, pattern)
}