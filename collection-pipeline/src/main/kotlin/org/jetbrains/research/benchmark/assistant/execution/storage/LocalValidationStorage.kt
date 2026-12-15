package org.jetbrains.research.benchmark.assistant.execution.storage

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.execution.DockerfileValidatedTask
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidatedTask
import org.jetbrains.research.benchmark.assistant.execution.logger
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder

/**
 * The validation storage of a local run, kept in [files], the run's queue files. A found task is an item of
 * [StageDataSlot.TASK_INSTANCES], and stays RUNNING there until it is accepted or rejected. Meanwhile it also waits in
 * the file of its later stage, [StageDataSlot.EXECUTION_VALIDATED] or [StageDataSlot.DOCKERFILE_VALIDATED], so every
 * change to a task in a later stage writes both files.
 *
 * Only one worker runs at a time, so the first claim of a run puts back whatever the run before it left between the
 * stages.
 */
class LocalValidationStorage(private val files: SearchStorage) : ValidationStorage {

    private val recovery = Mutex()
    private var recovered = false

    override suspend fun addFoundTasks(tasks: List<SWETaskBuilder>) =
        files.saveNewItems(StageDataSlot.TASK_INSTANCES, tasks.map(::SearchItem), FOUND_TASK)

    override suspend fun countTasksWaitingForValidation(): Int = files.countPendingItems(StageDataSlot.TASK_INSTANCES, FOUND_TASK)

    override suspend fun containsTask(taskInstanceId: String): Boolean = files.containsTask(taskInstanceId)

    override suspend fun claimForExecutionValidation(): SearchItem<SWETaskBuilder>? {
        returnUnfinishedOnce()
        return files.readNewItemToProcess(StageDataSlot.TASK_INSTANCES, FOUND_TASK)
    }

    override suspend fun claimForDockerfileValidation(): SearchItem<ExecutionValidatedTask>? {
        returnUnfinishedOnce()
        while (true) {
            val claimed = files.readNewItemToProcess(StageDataSlot.EXECUTION_VALIDATED, WAITING_FOR_DOCKERFILE) ?: return null
            val instanceId = claimed.value.task.instanceId
            if (isWaitingForImageBake(instanceId)) {
                // Moving this task to the bake reached the bake's file but failed to mark it done here. Validating its
                // Dockerfile again would only repeat that work.
                logger.info { "$instanceId is already queued for baking" }
                files.updateItemStatus(StageDataSlot.EXECUTION_VALIDATED, claimed, TaskStatus.SUCCESS, WAITING_FOR_DOCKERFILE)
                continue
            }
            // A task resumed after a run stopped is PENDING again, as returnUnfinishedOnce left it.
            setFoundTaskStatus(instanceId, TaskStatus.RUNNING)
            return claimed
        }
    }

    override suspend fun claimForImageBake(): SearchItem<DockerfileValidatedTask>? {
        returnUnfinishedOnce()
        val claimed = files.readNewItemToProcess(StageDataSlot.DOCKERFILE_VALIDATED, WAITING_FOR_BAKE) ?: return null
        setFoundTaskStatus(claimed.value.task.instanceId, TaskStatus.RUNNING)
        return claimed
    }

    // The found task stays RUNNING: it is done only once it is accepted or rejected in a later stage.
    override suspend fun moveToDockerfileValidation(validated: ExecutionValidatedTask) =
        files.replaceItems(StageDataSlot.EXECUTION_VALIDATED, listOf(SearchItem(validated)), WAITING_FOR_DOCKERFILE)

    // The task goes into the bake's file before it is marked done in Dockerfile validation's. A failure in between
    // leaves it in both, which the next claim for Dockerfile validation cleans up, rather than in neither.
    override suspend fun moveToImageBake(validated: DockerfileValidatedTask) {
        files.replaceItems(StageDataSlot.DOCKERFILE_VALIDATED, listOf(SearchItem(validated)), WAITING_FOR_BAKE)
        setStageItemStatus(ValidationStage.DOCKERFILE_VALIDATION, validated.task.instanceId, TaskStatus.SUCCESS)
    }

    // The dataset first, so that SUCCESS means the task is in it. A failed write throws DatasetWriteException, which the
    // image bake retries like a failed bake. The local memory keeps the acceptance for later runs; see ImageBakeStep.
    override suspend fun accept(stage: ValidationStage, task: SWETask, strategy: ValidationStrategy?) {
        files.saveFullTask(task)
        setVerdict(stage, task.instanceId, TaskStatus.SUCCESS)
    }

    // The reason is only in the log: the files keep no results to clear.
    override suspend fun reject(stage: ValidationStage, task: SWETaskBuilder, rejection: ExecutionValidationMemoryStatus.Rejected) =
        setVerdict(stage, task.instanceId, TaskStatus.FAILED)

    override suspend fun fail(stage: ValidationStage, instanceId: String) = setVerdict(stage, instanceId, TaskStatus.FAILED)

    // The found task first, so that a later stage's item is done only once its task has the verdict.
    private suspend fun setVerdict(stage: ValidationStage, instanceId: String, status: TaskStatus) {
        setFoundTaskStatus(instanceId, status)
        setStageItemStatus(stage, instanceId, status)
    }

    // Counted from the item in the file, which keeps the tries itself; [attempt] is what the claim read from it.
    override suspend fun recordFailedAttempt(stage: ValidationStage, instanceId: String, attempt: Int): Boolean {
        val lastAttempt = when (stage) {
            ValidationStage.EXECUTION_VALIDATION -> recordFailedAttempt(StageDataSlot.TASK_INSTANCES, FOUND_TASK, instanceId) { it.instanceId }
            ValidationStage.DOCKERFILE_VALIDATION -> recordFailedAttempt(StageDataSlot.EXECUTION_VALIDATED, WAITING_FOR_DOCKERFILE, instanceId) { it.task.instanceId }
            ValidationStage.IMAGE_BAKE -> recordFailedAttempt(StageDataSlot.DOCKERFILE_VALIDATED, WAITING_FOR_BAKE, instanceId) { it.task.instanceId }
        }
        if (lastAttempt && stage != ValidationStage.EXECUTION_VALIDATION) setFoundTaskStatus(instanceId, TaskStatus.FAILED)
        return lastAttempt
    }

    // In a later stage the found task stays RUNNING, waiting there; the next run's first claim returns it with the item.
    override suspend fun putBack(stage: ValidationStage, instanceId: String) =
        if (stage == ValidationStage.EXECUTION_VALIDATION) setFoundTaskStatus(instanceId, TaskStatus.PENDING)
        else setStageItemStatus(stage, instanceId, TaskStatus.PENDING)

    private suspend fun setFoundTaskStatus(instanceId: String, status: TaskStatus) =
        setStatus(StageDataSlot.TASK_INSTANCES, FOUND_TASK, instanceId, status) { it.instanceId }

    /** The status of the task's item in [stage]'s own file; execution validation has none besides the found task. */
    private suspend fun setStageItemStatus(stage: ValidationStage, instanceId: String, status: TaskStatus) = when (stage) {
        ValidationStage.EXECUTION_VALIDATION -> Unit
        ValidationStage.DOCKERFILE_VALIDATION -> setStatus(StageDataSlot.EXECUTION_VALIDATED, WAITING_FOR_DOCKERFILE, instanceId, status) { it.task.instanceId }
        ValidationStage.IMAGE_BAKE -> setStatus(StageDataSlot.DOCKERFILE_VALIDATED, WAITING_FOR_BAKE, instanceId, status) { it.task.instanceId }
    }

    /**
     * Sets the status of the task's item in [slot], the unfinished one if there are several: a later stage's file keeps
     * the finished items of earlier runs. Tasks from an input dataset have no found-task item, so that finds nothing.
     */
    private suspend fun <T> setStatus(slot: StageDataSlot, serializer: KSerializer<T>, instanceId: String, status: TaskStatus, idOf: (T) -> String) {
        val items = files.readAllItemsInSlot(slot, serializer).filter { idOf(it.value) == instanceId }
        val item = items.firstOrNull { !it.isFinished() } ?: items.lastOrNull() ?: return
        files.updateItemStatus(slot, item, status, serializer)
    }

    private suspend fun <T> recordFailedAttempt(slot: StageDataSlot, serializer: KSerializer<T>, instanceId: String, idOf: (T) -> String): Boolean {
        val item = checkNotNull(unfinishedItem(slot, serializer, instanceId, idOf)) { "$instanceId is not claimed in $slot" }
        return files.recordFailedAttempt(slot, item, serializer)
    }

    private suspend fun <T> unfinishedItem(slot: StageDataSlot, serializer: KSerializer<T>, instanceId: String, idOf: (T) -> String) =
        unfinishedItems(slot, serializer).firstOrNull { idOf(it.value) == instanceId }

    private suspend fun <T> unfinishedItems(slot: StageDataSlot, serializer: KSerializer<T>) =
        files.readAllItemsInSlot(slot, serializer).filterNot { it.isFinished() }

    private fun SearchItem<*>.isFinished() = status == TaskStatus.SUCCESS || status == TaskStatus.FAILED

    private suspend fun returnUnfinishedOnce() = recovery.withLock {
        if (recovered) return@withLock
        returnUnfinished(StageDataSlot.EXECUTION_VALIDATED, WAITING_FOR_DOCKERFILE) { it.task.instanceId }
        returnUnfinished(StageDataSlot.DOCKERFILE_VALIDATED, WAITING_FOR_BAKE) { it.task.instanceId }
        recovered = true
    }

    /** Puts the items a stopped run left in [slot] back to wait there, with their found tasks. */
    private suspend fun <T> returnUnfinished(slot: StageDataSlot, serializer: KSerializer<T>, idOf: (T) -> String) {
        for (item in unfinishedItems(slot, serializer)) {
            val instanceId = idOf(item.value)
            // The item first: a PENDING task whose item stayed RUNNING would be validated again from scratch, as nothing
            // could claim the item.
            try {
                files.updateItemStatus(slot, item, TaskStatus.PENDING, serializer)
                setFoundTaskStatus(instanceId, TaskStatus.PENDING)
                logger.info { "Returned $instanceId to the queue: the run before stopped before it was finished" }
            } catch (ex: Exception) {
                logger.error { "Could not return $instanceId to the queue, it stays RUNNING: ${ex.message}" }
            }
        }
    }

    // A finished bake doesn't count: it can be an earlier run's, of a task that is now validated again.
    private suspend fun isWaitingForImageBake(instanceId: String): Boolean =
        unfinishedItem(StageDataSlot.DOCKERFILE_VALIDATED, WAITING_FOR_BAKE, instanceId) { it.task.instanceId } != null
}

private val FOUND_TASK = SWETaskBuilder.serializer()
private val WAITING_FOR_DOCKERFILE = ExecutionValidatedTask.serializer()
private val WAITING_FOR_BAKE = DockerfileValidatedTask.serializer()
