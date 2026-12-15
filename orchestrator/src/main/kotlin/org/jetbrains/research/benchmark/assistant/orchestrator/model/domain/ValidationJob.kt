package org.jetbrains.research.benchmark.assistant.orchestrator.model.domain

import kotlinx.serialization.Serializable
import kotlin.time.Instant

/**
 * A single validation job. One per search result batch.
 * Maps 1:1 to a TeamCity validation execution build when scheduled.
 */
@Serializable
data class ValidationJob(
    val id: String,
    val pipelineRunId: String,
    val taskInstanceId: String? = null,
    val status: ValidationJobStatus,
    val createdAt: Instant,
    val updatedAt: Instant,
    val errorMessage: String? = null,
    // Link to this build in the TeamCity web UI; null when TeamCity is disabled (local/Noop runs,
    // where the build id is a fake UUID that wouldn't resolve).
    val webUrl: String? = null,
)
