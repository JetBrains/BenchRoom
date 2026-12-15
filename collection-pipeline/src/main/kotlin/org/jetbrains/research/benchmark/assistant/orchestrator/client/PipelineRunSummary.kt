package org.jetbrains.research.benchmark.assistant.orchestrator.client

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.Collection

/** The part of the orchestrator's `GET /api/runs/{id}` response the pipeline reads. */
@Serializable
data class PipelineRunSummary(
    val id: String,
    val collection: Collection,
)
