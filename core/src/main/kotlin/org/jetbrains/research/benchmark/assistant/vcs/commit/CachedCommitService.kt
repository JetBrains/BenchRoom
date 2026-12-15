package org.jetbrains.research.benchmark.assistant.vcs.commit

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.common.util.InMemoryCache

internal class CachedCommitService(
    private val delegate: CommitService,
    private val cache: InMemoryCache = InMemoryCache(),
): CommitService {
    override suspend fun getFilePatches(commit: Commit): List<FilePatch> = cache.getOrPutSuspend(
        ::getFilePatches, commit
    ) {
        delegate.getFilePatches(commit)
    }

    override suspend fun getDiffs(commit: Commit): String = cache.getOrPutSuspend(
        ::getDiffs, commit
    ){
        delegate.getDiffs(commit)
    }

    override suspend fun isInBranch(
        commit: Commit,
        branch: String
    ): Boolean  = cache.getOrPutSuspend(
        ::isInBranch, commit, branch
    ) {
        delegate.isInBranch(commit, branch)
    }

    override suspend fun getCommits(owner: String, repo: String, query: String): List<Commit> = cache.getOrPutSuspend(
        ::getCommits, owner, repo, query
    ) {
        delegate.getCommits(owner, repo, query)
    }

    override suspend fun getPullRequestsNumbers(commit: Commit): List<Int> = cache.getOrPutSuspend(
        ::getPullRequestsNumbers, commit
    ) {
        delegate.getPullRequestsNumbers(commit)
    }
}