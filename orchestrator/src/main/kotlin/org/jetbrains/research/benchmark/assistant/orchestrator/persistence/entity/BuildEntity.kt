package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.entity

import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.Build
import kotlin.time.Instant

data class BuildEntity(
    val id: String,
    val buildConfigId: String,
    val pipelineRunId: String,
    val validationBatchId: String?,
    val status: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val errorMessage: String?,
)

fun BuildEntity.toBuild() = Build(
    id = id,
    buildConfigId = buildConfigId,
    pipelineRunId = pipelineRunId,
    validationBatchId = validationBatchId,
    status = BuildState.valueOf(status),
    createdAt = createdAt,
    updatedAt = updatedAt,
    errorMessage = errorMessage,
)

fun Build.toEntity() = BuildEntity(
    id = id,
    buildConfigId = buildConfigId,
    pipelineRunId = pipelineRunId,
    validationBatchId = validationBatchId,
    status = status.name,
    createdAt = createdAt,
    updatedAt = updatedAt,
    errorMessage = errorMessage,
)
