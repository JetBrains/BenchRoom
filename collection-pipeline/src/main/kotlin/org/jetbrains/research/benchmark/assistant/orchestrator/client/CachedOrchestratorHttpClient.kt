package org.jetbrains.research.benchmark.assistant.orchestrator.client

import org.jetbrains.research.benchmark.assistant.common.util.InMemoryCache
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RunConfig

class CachedOrchestratorHttpClient(
    private val delegate: OrchestratorHttpClient,
    private val cache: InMemoryCache = InMemoryCache(),
) : OrchestratorHttpClient by delegate {

    override suspend fun getConfig(pipelineRunId: String): RunConfig? = cache.getOrPutSuspend(
        function = ::getConfig, pipelineRunId,
    ) {
        delegate.getConfig(pipelineRunId)
    }

    override suspend fun getPipelineRun(id: String): PipelineRunSummary? = cache.getOrPutSuspend(
        function = ::getPipelineRun, id,
    ) {
        delegate.getPipelineRun(id)
    }
}
