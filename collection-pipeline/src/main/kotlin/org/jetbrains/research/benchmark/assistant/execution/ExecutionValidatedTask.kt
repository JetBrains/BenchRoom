package org.jetbrains.research.benchmark.assistant.execution

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder

/** A task the agent accepted, with what it found, waiting for Dockerfile validation. */
@Serializable
data class ExecutionValidatedTask(
    val task: SWETaskBuilder,
    val report: ExecutionValidationRuntimeReport,
)
