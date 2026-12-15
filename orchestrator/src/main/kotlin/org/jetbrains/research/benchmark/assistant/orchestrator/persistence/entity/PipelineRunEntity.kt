package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.entity

import org.jetbrains.research.benchmark.assistant.common.model.domain.Collection
import org.jetbrains.research.benchmark.assistant.common.model.domain.PipelineRunParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.PipelineRun
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunStatus
import kotlin.time.Instant

/** A run as stored; its [RunStatus] is derived from its builds, so only [PipelineRun] has one. */
data class PipelineRunEntity(
    val id: String,
    val collection: Collection,
    val parameters: PipelineRunParameters?,
    val ownerEmail: String,
    val tracksFoundTasks: Boolean,
    val createdAt: Instant,
    val updatedAt: Instant,
)

fun PipelineRunEntity.toPipelineRun(status: RunStatus) = PipelineRun(
    id = id,
    collection = collection,
    parameters = parameters,
    ownerEmail = ownerEmail,
    tracksFoundTasks = tracksFoundTasks,
    createdAt = createdAt,
    updatedAt = updatedAt,
    status = status,
)
