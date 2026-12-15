package org.jetbrains.research.benchmark.assistant.statistics

import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage

interface ExecutionStatsCollector {
    suspend fun recordValidation(instanceId: String, stage: ValidationStage, elapsedMs: Long, result: TaskValidationOutcome)

    /** Time [stage] spent on a task without deciding its outcome; [recordValidation] does that once, later. */
    suspend fun recordElapsed(stage: ValidationStage, elapsedMs: Long)
    fun snapshot(): ExecutionValidationStatistics
}

object NoopExecutionStatsCollector : ExecutionStatsCollector {
    override suspend fun recordValidation(instanceId: String, stage: ValidationStage, elapsedMs: Long, result: TaskValidationOutcome) = Unit
    override suspend fun recordElapsed(stage: ValidationStage, elapsedMs: Long) = Unit
    override fun snapshot(): ExecutionValidationStatistics = ExecutionValidationStatistics(
        attempted = 0,
        accepted = 0,
        rejected = 0,
        totalElapsedMs = 0,
        executionValidationElapsedMs = 0,
        dockerfileValidationElapsedMs = 0,
        imageBakeElapsedMs = 0,
        rejectionReasons = emptyMap(),
        acceptedInstances = emptyList(),
        rejectedInstances = emptyList(),
    )
}
