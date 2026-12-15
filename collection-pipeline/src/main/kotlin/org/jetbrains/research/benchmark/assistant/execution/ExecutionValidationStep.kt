package org.jetbrains.research.benchmark.assistant.execution

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationMemoryStorage
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.RejectionReason
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ExecutionValidationConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.execution.storage.ValidationStorage
import org.jetbrains.research.benchmark.assistant.execution.storage.record
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.statistics.ExecutionStatsCollector
import org.jetbrains.research.benchmark.assistant.statistics.TaskValidationOutcome
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.selectCloneUrl
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.TimeSource

/**
 * Claims one found task and runs the agent on it, moving the task on to Dockerfile validation when the agent accepts
 * it. With [reuseAcceptedTasks], a task memory remembers as accepted under the strategy of [executionValidationConfig]
 * is completed with the remembered results instead.
 */
internal suspend fun executionValidationStep(
    storage: ValidationStorage,
    memory: ExecutionValidationMemoryStorage,
    executionValidationConfig: ExecutionValidationConfig,
    reuseAcceptedTasks: Boolean = true,
    onValidationComplete: suspend (TaskExecutionValidationResult) -> Unit,
    statsCollector: ExecutionStatsCollector,
    newExecutionValidator: () -> ExecutionValidator,
    timeSource: TimeSource = TimeSource.Monotonic,
    laterStages: LaterStageWork = LaterStageWork(),
): ExecutionStep {
    val taskInstanceItem = storage.claimForExecutionValidation() ?: return ExecutionStep.NO_TASK

    val completions = mutableListOf<TaskExecutionValidationResult>()
    val instanceId = taskInstanceItem.value.instanceId
    val validationStrategy = executionValidationConfig.validationStrategy
    var step = ExecutionStep.RAN
    processClaimed(storage, ValidationStage.EXECUTION_VALIDATION, instanceId) {
        logger.info { "Executing task instance: $instanceId" }
        val timeMark = timeSource.markNow()
        val attempt = try {
            // Memory is shared by all collections, so the acceptance may be another collection's. It holds the results
            // the stages produced, and completing the task writes them into this one's.
            val remembered = if (reuseAcceptedTasks) memory.getStatus(instanceId, validationStrategy) else null
            if (remembered is ExecutionValidationMemoryStatus.Accepted) {
                taskInstanceItem.value.selectCloneUrl(executionValidationConfig.cloneMethod)
                ValidationAttempt.Remembered(remembered)
            } else {
                ValidationAttempt.Ran(newExecutionValidator().validate(taskInstanceItem.value))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: CredentialRejectedException) {
            throw e
        } catch (ex: Exception) {
            logger.info { "Execution validation failed unexpectedly for $instanceId: ${ex.message}" }
            ValidationAttempt.Ran(ExecutionValidationResult.Rejected(RejectionReason.Unexpected(cause = ex)))
        }
        if (attempt is ValidationAttempt.Remembered) step = ExecutionStep.REMEMBERED

        handleValidationAttempt(
            attempt = attempt,
            validationStrategy = validationStrategy,
            elapsedMs = timeMark.elapsedNow().inWholeMilliseconds,
            taskInstanceItem = taskInstanceItem,
            storage = storage,
            onValidationComplete = { completions += it },
            statsCollector = statsCollector,
            laterStages = laterStages,
        )
    }
    reportCompletions(completions, onValidationComplete)
    return step
}

internal enum class ExecutionStep {
    NO_TASK,

    /** Memory had an earlier acceptance under the same strategy: no container ran. */
    REMEMBERED,

    /** The validator ran, also when it failed unexpectedly. */
    RAN,
}

/**
 * A task's result, or an acceptance under the same strategy that memory holds, possibly from another dataset, in which
 * case it isn't validated again. A rejection is never remembered: the task is validated again.
 */
private sealed interface ValidationAttempt {
    data class Ran(val result: ExecutionValidationResult) : ValidationAttempt
    data class Remembered(val accepted: ExecutionValidationMemoryStatus.Accepted) : ValidationAttempt
}

/**
 * A task the agent accepted reaches the stats once its Dockerfile validation has decided on it, and
 * [onValidationComplete] once its image bake has written it to the dataset, so both still count each task once.
 */
private suspend fun handleValidationAttempt(
    attempt: ValidationAttempt,
    validationStrategy: ValidationStrategy,
    elapsedMs: Long,
    taskInstanceItem: SearchItem<SWETaskBuilder>,
    storage: ValidationStorage,
    onValidationComplete: suspend (TaskExecutionValidationResult) -> Unit,
    statsCollector: ExecutionStatsCollector,
    laterStages: LaterStageWork,
) {
    val instanceId = taskInstanceItem.value.instanceId
    suspend fun finish(outcome: ExecutionValidationMemoryStatus, statsOutcome: TaskValidationOutcome, errorMessage: String?) {
        storage.record(ValidationStage.EXECUTION_VALIDATION, taskInstanceItem.value, outcome)
        statsCollector.recordValidation(instanceId, ValidationStage.EXECUTION_VALIDATION, elapsedMs, statsOutcome)
        onValidationComplete(
            TaskExecutionValidationResult(
                taskId = instanceId,
                success = outcome is ExecutionValidationMemoryStatus.Accepted,
                errorMessage = errorMessage,
            )
        )
    }

    when (attempt) {
        is ValidationAttempt.Remembered -> {
            logger.info { "Execution result for $instanceId was already accepted under this validation strategy; skipping re-validation" }
            taskInstanceItem.value.strategy = attempt.accepted.validationStrategy
            finish(attempt.accepted, TaskValidationOutcome.PreviouslyAccepted, errorMessage = null)
        }
        is ValidationAttempt.Ran -> when (val result = attempt.result) {
            is ExecutionValidationResult.Accepted -> {
                val validated = asPersisted(ExecutionValidatedTask(task = taskInstanceItem.value, report = result.report))
                statsCollector.recordElapsed(ValidationStage.EXECUTION_VALIDATION, elapsedMs)
                // Queueing the task for Dockerfile validation is the last write: once that queue has the task, nothing may
                // put it back in this queue as well. Not cancellable, so a cancellation can't arrive between the write and
                // the claim guard's decision. The task is SUCCESS only once it is in the dataset.
                withContext(NonCancellable) { storage.moveToDockerfileValidation(validated) }
                val dockerfileStage = if (laterStages.validatesDockerfiles) "validation" else "generation"
                logger.info { "Execution result for $instanceId is accepted; its Dockerfile is queued for $dockerfileStage" }
            }
            is ExecutionValidationResult.Rejected -> when (val reason = result.reason) {
                is RejectionReason.Unexpected -> retryOrFail(
                    storage = storage,
                    stage = ValidationStage.EXECUTION_VALIDATION,
                    instanceId = instanceId,
                    attempt = taskInstanceItem.attempt,
                    reason = reason,
                    elapsedMs = elapsedMs,
                    statsCollector = statsCollector,
                    onValidationComplete = onValidationComplete,
                )
                else -> {
                    logger.info { "Execution result for $instanceId is rejected: ${reason.comments}" }
                    finish(
                        outcome = ExecutionValidationMemoryStatus.Rejected(instanceId, validationStrategy, comment = reason.comments),
                        statsOutcome = TaskValidationOutcome.Rejected(reason),
                        errorMessage = reason.comments,
                    )
                }
            }
        }
    }
}

/**
 * The JSON round trip hands Dockerfile validation the same object a file slot or the orchestrator would, also from an
 * in-memory slot, without the fields that are not persisted, such as command outputs.
 */
private fun asPersisted(validated: ExecutionValidatedTask): ExecutionValidatedTask =
    stageOutputJson.decodeFromString(
        ExecutionValidatedTask.serializer(),
        stageOutputJson.encodeToString(ExecutionValidatedTask.serializer(), validated),
    )

private val stageOutputJson = Json { encodeDefaults = true }
