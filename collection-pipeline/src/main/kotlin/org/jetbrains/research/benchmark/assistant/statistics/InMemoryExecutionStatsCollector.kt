package org.jetbrains.research.benchmark.assistant.statistics

import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong

class InMemoryExecutionStatsCollector : ExecutionStatsCollector {
    private val elapsedMs = ValidationStage.entries.associateWith { AtomicLong() }
    private val accepted = ConcurrentLinkedQueue<String>()
    private val rejected = ConcurrentLinkedQueue<RejectedRecord>()

    private data class RejectedRecord(val instanceId: String, val result: TaskValidationOutcome)

    override suspend fun recordValidation(instanceId: String, stage: ValidationStage, elapsedMs: Long, result: TaskValidationOutcome) {
        recordElapsed(stage, elapsedMs)
        if (result is TaskValidationOutcome.Accepted || result is TaskValidationOutcome.PreviouslyAccepted) {
            accepted.add(instanceId)
        } else {
            rejected.add(RejectedRecord(instanceId = instanceId, result = result))
        }
    }

    override suspend fun recordElapsed(stage: ValidationStage, elapsedMs: Long) {
        this.elapsedMs.getValue(stage).addAndGet(elapsedMs)
    }

    override fun snapshot(): ExecutionValidationStatistics {
        val acceptedList = accepted.toList()
        val rejectedList = rejected.toList()
        val executionValidationElapsedMs = elapsedMs.getValue(ValidationStage.EXECUTION_VALIDATION).get()
        val dockerfileValidationElapsedMs = elapsedMs.getValue(ValidationStage.DOCKERFILE_VALIDATION).get()
        val imageBakeElapsedMs = elapsedMs.getValue(ValidationStage.IMAGE_BAKE).get()
        val rejectedInstances = rejectedList.map { RejectedInstance(it.instanceId, it.result.toString()) }
        return ExecutionValidationStatistics(
            attempted = acceptedList.size + rejectedList.size,
            accepted = acceptedList.size,
            rejected = rejectedList.size,
            totalElapsedMs = executionValidationElapsedMs + dockerfileValidationElapsedMs + imageBakeElapsedMs,
            executionValidationElapsedMs = executionValidationElapsedMs,
            dockerfileValidationElapsedMs = dockerfileValidationElapsedMs,
            imageBakeElapsedMs = imageBakeElapsedMs,
            rejectionReasons = rejectedInstances.groupingBy { it.reason }.eachCount(),
            acceptedInstances = acceptedList,
            rejectedInstances = rejectedInstances,
        )
    }
}
