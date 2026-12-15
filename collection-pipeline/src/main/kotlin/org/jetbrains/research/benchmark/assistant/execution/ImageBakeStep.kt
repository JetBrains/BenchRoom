package org.jetbrains.research.benchmark.assistant.execution

import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationMemoryStorage
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.content.BakeResult
import org.jetbrains.research.benchmark.assistant.docker.content.ImageBaker
import org.jetbrains.research.benchmark.assistant.execution.storage.ValidationStorage
import org.jetbrains.research.benchmark.assistant.execution.storage.acceptance
import org.jetbrains.research.benchmark.assistant.search.stage.storage.DatasetWriteException
import org.jetbrains.research.benchmark.assistant.statistics.ExecutionStatsCollector
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import org.jetbrains.research.benchmark.assistant.tasks.extractTasksFromFile
import java.nio.file.Path
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.TimeSource

/**
 * Claims one task whose Dockerfile was validated, bakes its image, and writes the baked task to the dataset, the only
 * place the dataset is written apart from a task completed from an earlier acceptance. Returns false when there was no
 * task to claim.
 */
internal suspend fun imageBakeStep(
    storage: ValidationStorage,
    memory: ExecutionValidationMemoryStorage,
    onValidationComplete: suspend (TaskExecutionValidationResult) -> Unit,
    statsCollector: ExecutionStatsCollector,
    newImageBaker: () -> ImageBaker,
    newContainerService: () -> DockerContainerService = { DockerContainerService() },
    timeSource: TimeSource = TimeSource.Monotonic,
): Boolean {
    val item = storage.claimForImageBake() ?: return false

    val completions = mutableListOf<TaskExecutionValidationResult>()
    val complete: suspend (TaskExecutionValidationResult) -> Unit = { completions += it }
    val instanceId = item.value.task.instanceId
    processClaimed(storage, ValidationStage.IMAGE_BAKE, instanceId) {
        suspend fun failAttempt(reason: String) {
            if (storage.recordFailedAttempt(ValidationStage.IMAGE_BAKE, instanceId, item.attempt)) complete(bakeFailure(instanceId, reason))
        }

        val timeMark = timeSource.markNow()
        val result = try {
            newImageBaker().bake(item.value, newContainerService())
        } catch (ex: Exception) {
            // A timeout inside the bake, such as a push's, is a CancellationException too. Only one that
            // arrives while this run is cancelled stops it; any other fails this item.
            if (ex is CancellationException) currentCoroutineContext().ensureActive()
            logger.info { "Image bake failed unexpectedly for $instanceId: ${ex.message}" }
            statsCollector.recordElapsed(ValidationStage.IMAGE_BAKE, timeMark.elapsedNow().inWholeMilliseconds)
            failAttempt("Image bake failed: ${ex.message}")
            return@processClaimed
        }
        // Only the time: Dockerfile validation has already counted the task and its outcome.
        statsCollector.recordElapsed(ValidationStage.IMAGE_BAKE, timeMark.elapsedNow().inWholeMilliseconds)

        when (result) {
            is BakeResult.Baked -> {
                val baked = item.value.task.withImageUrl(result.imageUrl)
                // A failed local dataset write is retried like a failed bake. An orchestrator write that failed reaches
                // the claim guard, which returns the task to the queue.
                try {
                    storage.accept(ValidationStage.IMAGE_BAKE, baked, item.value.strategy)
                } catch (ex: DatasetWriteException) {
                    logger.error { "Failed to write $instanceId to the dataset: ${ex.message}" }
                    failAttempt("Writing the dataset failed: ${ex.message}")
                    return@processClaimed
                }
                logger.info { if (result.imageUrl == null) "$instanceId is saved in the dataset without an image" else "$instanceId is saved in the dataset" }
                // In this order, so that SUCCESS and a remembered acceptance both mean the task is in the dataset. A
                // failure after the dataset write stops the run; the next run then saves the task again over the output
                // it left. A task from an input dataset was validated elsewhere, under no strategy this run knows.
                item.value.strategy?.let { memory.saveStatus(acceptance(baked, it)) }
                complete(TaskExecutionValidationResult(taskId = instanceId, success = true))
            }
            is BakeResult.Failed -> {
                logger.info { "Image bake for $instanceId failed: ${result.reason}" }
                storage.fail(ValidationStage.IMAGE_BAKE, instanceId)
                complete(bakeFailure(instanceId, "Image bake failed: ${result.reason}"))
            }
        }
    }
    reportCompletions(completions, onValidationComplete)
    return true
}

private fun bakeFailure(instanceId: String, reason: String) =
    TaskExecutionValidationResult(taskId = instanceId, success = false, errorMessage = reason)

private fun SWETask.withImageUrl(imageUrl: String?): SWETask = SWETask(
    instanceId = instanceId,
    problemContext = problemContext,
    repository = repository.copy(environment = repository.environment?.copy(imageUrl = imageUrl)),
    codeChange = codeChange,
    tests = tests,
    unknownEntries = unknownEntries,
)

/**
 * Puts the tasks of an existing dataset straight into a local run's bake queue file, so that only the bake runs on
 * them. They skip the earlier stages, and have no found-task item in [files].
 */
internal suspend fun queueDatasetForBake(datasetPath: Path, files: SearchStorage, isDockerInDocker: Boolean) {
    val (withDockerfile, withoutDockerfile) = extractTasksFromFile<SWETask>(datasetPath)
        .partition { it.repository.environment?.dockerFileContent != null }
    withoutDockerfile.forEach { logger.warning { "${it.instanceId} in $datasetPath has no Dockerfile; it is not baked" } }
    files.saveNewItems(
        slot = StageDataSlot.DOCKERFILE_VALIDATED,
        newItems = withDockerfile.map { SearchItem(DockerfileValidatedTask(it, isDockerInDocker)) },
        serializer = DockerfileValidatedTask.serializer(),
    )
    logger.info { "Queued ${withDockerfile.size} tasks from $datasetPath for baking" }
}
