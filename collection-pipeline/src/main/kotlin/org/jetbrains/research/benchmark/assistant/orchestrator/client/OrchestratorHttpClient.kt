package org.jetbrains.research.benchmark.assistant.orchestrator.client

import org.jetbrains.research.benchmark.assistant.common.model.domain.*
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RunConfig

interface OrchestratorHttpClient {

    suspend fun getConfig(pipelineRunId: String): RunConfig?

    suspend fun getPipelineRun(id: String): PipelineRunSummary?

    /** Both throw rather than return 0: a failed count is not "nothing pending". */
    suspend fun countTaskInstancesByBatchId(batchId: String, status: TaskStatus): Long

    suspend fun countTaskInstancesByCollectionId(collectionId: String, status: TaskStatus): Long

    /**
     * Whether [collectionId] already holds [taskInstanceId], in any state. Throws rather than return
     * false when the orchestrator cannot answer, leaving the decision to the caller. Search's filter
     * lets the change through then: the upload skips it anyway if the dataset already holds it.
     */
    suspend fun isTaskInCollection(collectionId: String, taskInstanceId: String): Boolean

    /*
     * The task instance writes below throw IOException once transient failures have been retried,
     * because a silently lost write drops collected tasks or leaves them RUNNING forever.
     * The remaining writes are best-effort: they retry the same way, then log and return false.
     * A write for a task a worker claimed throws [TaskRemovedException] instead when the task is no
     * longer RUNNING in the worker's batch, as when it was removed while the worker held it: there is
     * nothing left to write.
     */

    suspend fun uploadTaskInstances(collectionId: String, searchRunId: String, items: List<TaskInstance>)

    /**
     * Saves the results a validation stage found for [item] in [collectionId] and puts it back in the queue as
     * PENDING, for the stage those results lead to, in one write. [batchId] is the batch the worker claimed it from.
     */
    suspend fun saveStageResults(collectionId: String, item: TaskInstance, batchId: String)

    /**
     * Transitions the task's status in [collectionId] and, when [newAttemptNumber] is non-null,
     * persists the updated attempt count so a subsequent re-claim reads the real number instead of
     * restarting from zero. [batchId] is the batch the worker claimed the task from.
     */
    suspend fun updateTaskInstanceStatus(
        collectionId: String,
        taskInstanceId: String,
        batchId: String,
        newStatus: TaskStatus,
        newAttemptNumber: Int? = null,
    )

    /**
     * Completes the task in [collectionId] with its status, strategy and results, and the content of
     * [task] as it was validated, all in one write. [batchId] is the batch the worker claimed the task from.
     */
    suspend fun recordValidationOutcome(
        collectionId: String,
        outcome: ExecutionValidationMemoryStatus,
        task: TaskInstance,
        batchId: String,
    )

    /**
     * Atomically claims the next PENDING task in [batchId] that waits for [stage], transitioning it to RUNNING.
     * Returns [ClaimResult.NoPendingTasks] only when the orchestrator explicitly reports
     * no work left; transport/5xx failures surface as [ClaimResult.TransientError] so
     * callers can retry or abort instead of misreading them as "no tasks".
     */
    suspend fun claimNextTaskInstance(batchId: String, stage: ValidationStage): ClaimResult

    /**
     * Returns the cached setup commands for `(owner, repo)`, or null if nothing is recorded.
     */
    suspend fun getProjectSetupCommands(owner: String, repo: String): Map<String, List<String>>?

    /**
     * Upserts (overwrites) the setup commands for `commands.owner`/`commands.repo`. Returns true
     * when the orchestrator accepted the write.
     */
    suspend fun saveProjectSetupCommands(commands: ProjectSetupCommands): Boolean

    /** Updates the current TeamCity worker's persisted build state. */
    suspend fun updateBuildStatus(
        buildId: String,
        status: BuildState,
        errorMessage: String? = null,
    ): Boolean
}
