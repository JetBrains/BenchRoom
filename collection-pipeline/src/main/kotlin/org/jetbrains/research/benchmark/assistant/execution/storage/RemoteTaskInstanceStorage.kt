package org.jetbrains.research.benchmark.assistant.execution.storage

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import org.jetbrains.research.benchmark.assistant.execution.logger
import org.jetbrains.research.benchmark.assistant.orchestrator.client.ClaimResult
import org.jetbrains.research.benchmark.assistant.orchestrator.client.OrchestratorHttpClient
import org.jetbrains.research.benchmark.assistant.orchestrator.client.TaskRemovedException
import org.jetbrains.research.benchmark.assistant.orchestrator.client.toTaskInstance
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds

/**
 * The orchestrator's task instances of one pipeline run: the tasks its search found, and the queue its validation
 * stages claim from. Validation claims from the run's batch; a search has none, and only adds and counts tasks.
 *
 * Every write for a claimed task also sends the batch the worker claimed it from, and the orchestrator applies it only
 * while the task is still RUNNING in that batch. The task id alone is not enough: a task can be removed from the
 * collection while a worker validates it, and a later search can add it back with the same task id. The new task joins
 * a batch only when a later run starts, and every run makes new batches, so the orchestrator refuses the old worker's
 * write and it is dropped.
 */
class RemoteTaskInstanceStorage(
    private val batchId: String?,
    private val pipelineRunId: String,
    private val orchestratorClient: OrchestratorHttpClient,
) {
    /** Claims the next PENDING task waiting for [stage], or returns null when there is none. */
    suspend fun claimNext(stage: ValidationStage): TaskInstance? {
        val batchId = checkNotNull(batchId) { "Validation claims from its batch: pass --batch-id" }
        return when (val result = orchestratorClient.claimNextTaskInstance(batchId, stage)) {
            is ClaimResult.Claimed -> result.task
            ClaimResult.NoPendingTasks -> null
            is ClaimResult.TransientError -> throw IOException(result.message, result.cause)
        }
    }

    suspend fun countPending(): Int {
        val pending = if (batchId != null) {
            orchestratorClient.countTaskInstancesByBatchId(batchId, TaskStatus.PENDING)
        } else {
            orchestratorClient.countTaskInstancesByCollectionId(resolveCollectionId(), TaskStatus.PENDING)
        }
        return pending.toInt()
    }

    suspend fun contains(instanceId: String): Boolean = orchestratorClient.isTaskInCollection(resolveCollectionId(), instanceId)

    suspend fun upload(items: List<SearchItem<SWETaskBuilder>>) =
        orchestratorClient.uploadTaskInstances(resolveCollectionId(), searchRunId = pipelineRunId, items.map { it.toTaskInstance() })

    /**
     * Writes the claimed task's status, at most [STATUS_WRITE_ATTEMPTS] times until it goes through. The row is the only
     * record of the task that outlives the build, so the last failure is rethrown, which stops the run.
     */
    suspend fun updateStatus(instanceId: String, newStatus: TaskStatus, newAttemptNumber: Int? = null) =
        writeClaimed(instanceId, "move it to $newStatus", retried = true) { collectionId, batchId ->
            orchestratorClient.updateTaskInstanceStatus(collectionId, instanceId, batchId, newStatus, newAttemptNumber)
        }

    /** Completes the claimed task with [outcome], and the content of [task] as it was validated. Retried like [updateStatus]. */
    suspend fun recordOutcome(outcome: ExecutionValidationMemoryStatus, task: TaskInstance) =
        writeClaimed(outcome.taskInstanceId, "record its outcome", retried = true) { collectionId, batchId ->
            orchestratorClient.recordValidationOutcome(collectionId, outcome, task, batchId)
        }

    /**
     * Saves [task] with a stage's results and puts it back in the queue for the stage those results lead to. Not
     * retried: the task stays claimed until it goes through, so a failure puts it back at the stage it was at.
     */
    suspend fun saveStageResults(task: TaskInstance) =
        writeClaimed(task.instanceId, "save its stage results", retried = false) { collectionId, batchId ->
            orchestratorClient.saveStageResults(collectionId, task, batchId)
        }

    private suspend fun writeClaimed(
        instanceId: String,
        what: String,
        retried: Boolean,
        write: suspend (collectionId: String, batchId: String) -> Unit,
    ) {
        val batchId = checkNotNull(batchId) { "Only validation writes its tasks, and it claims them from its batch: pass --batch-id" }
        val collectionId = resolveCollectionId()
        val attempts = if (retried) STATUS_WRITE_ATTEMPTS else 1
        for (attempt in 1..attempts) {
            try {
                write(collectionId, batchId)
                return
            } catch (_: TaskRemovedException) {
                logger.info { "Task $instanceId was removed from its collection while it was claimed; not trying to $what" }
                return
            } catch (ex: Exception) {
                // A timeout inside the request is a CancellationException that did not cancel the job.
                if (ex is CancellationException) currentCoroutineContext().ensureActive()
                if (attempt == attempts) {
                    if (retried) logger.error { "Giving up trying to $what for $instanceId after $attempt attempts: ${ex.message}" }
                    throw ex
                }
                logger.warning { "Trying to $what for $instanceId failed, retrying: ${ex.message}" }
                delay(STATUS_WRITE_RETRY_DELAY)
            }
        }
    }

    private suspend fun resolveCollectionId(): String =
        orchestratorClient.getPipelineRun(pipelineRunId)?.collection?.id
            ?: error("Pipeline run '$pipelineRunId' not found on orchestrator")
}

private const val STATUS_WRITE_ATTEMPTS = 3

private val STATUS_WRITE_RETRY_DELAY = 5.seconds
