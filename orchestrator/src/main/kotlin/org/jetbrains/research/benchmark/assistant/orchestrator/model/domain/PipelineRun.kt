package org.jetbrains.research.benchmark.assistant.orchestrator.model.domain

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.Collection
import org.jetbrains.research.benchmark.assistant.common.model.domain.PipelineRunParameters
import kotlin.time.Instant

@Serializable
data class PipelineRun(
    val id: String,
    val collection: Collection,
    val parameters: PipelineRunParameters? = null,
    val ownerEmail: String,
    /**
     * Whether the tasks this search run finds are recorded against it. False for every validation run, and for
     * search runs started before that was recorded: their tasks can only be seen in the whole dataset.
     */
    val tracksFoundTasks: Boolean = false,
    val createdAt: Instant,
    val updatedAt: Instant,
    /** Derived from the run's TeamCity builds. */
    val status: RunStatus,
)
