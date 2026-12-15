package org.jetbrains.research.benchmark.assistant.vcs.pr

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.common.util.InMemoryCache
import org.jetbrains.research.benchmark.assistant.vcs.common.Comment

internal class CachedPRService(
    private val prServiceDelegate: PRService,
    private val cache: InMemoryCache = InMemoryCache(),
) : PRService {

    override suspend fun getPRContext(prId: PRIdentifier): PullRequestExtended = cache.getOrPutSuspend(
        ::getPRContext, prId
    ) {
        prServiceDelegate.getPRContext(prId)
    }

    override suspend fun getPRComments(prId: PRIdentifier): List<Comment> = cache.getOrPutSuspend(
        ::getPRComments, prId
    ) {
        prServiceDelegate.getPRComments(prId)
    }

    override suspend fun getDiffs(prId: PRIdentifier): String = cache.getOrPutSuspend(
        ::getDiffs, prId
    ) {
        prServiceDelegate.getDiffs(prId)
    }

    override suspend fun getFilePatches(prId: PRIdentifier): List<FilePatch> = cache.getOrPutSuspend(
        ::getFilePatches, prId
    ) {
        prServiceDelegate.getFilePatches(prId)
    }
}
