package org.jetbrains.research.benchmark.assistant.execution

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.RejectionReason
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.action.gitCredentialEnv
import org.jetbrains.research.benchmark.assistant.docker.content.DockerContentManager
import org.jetbrains.research.benchmark.assistant.docker.content.InvalidDockerfile
import org.jetbrains.research.benchmark.assistant.docker.content.ValidDockerfile
import org.jetbrains.research.benchmark.assistant.execution.storage.ValidationStorage
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.statistics.ExecutionStatsCollector
import org.jetbrains.research.benchmark.assistant.statistics.TaskValidationOutcome
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.TimeSource

/**
 * Claims one task the agent accepted, validates and repairs its Dockerfile, and moves it on to its image bake when
 * that passes. Returns false when there was no task to claim.
 */
internal suspend fun dockerfileValidationStep(
    storage: ValidationStorage,
    onValidationComplete: suspend (TaskExecutionValidationResult) -> Unit,
    statsCollector: ExecutionStatsCollector,
    newDockerContentManager: () -> DockerContentManager,
    newContainerService: () -> DockerContainerService = { DockerContainerService() },
    timeSource: TimeSource = TimeSource.Monotonic,
    laterStages: LaterStageWork = LaterStageWork(),
): Boolean {
    val item = storage.claimForDockerfileValidation() ?: return false

    val completions = mutableListOf<TaskExecutionValidationResult>()
    val instanceId = item.value.task.instanceId
    processClaimed(storage, ValidationStage.DOCKERFILE_VALIDATION, instanceId) {
        logger.info {
            if (laterStages.validatesDockerfiles) "Validating the Dockerfile of task instance: $instanceId"
            else "Generating the Dockerfile of task instance: $instanceId; it is not validated in a container (skip_container_validation)"
        }
        val timeMark = timeSource.markNow()
        val outcome = try {
            validateDockerfile(
                validated = item.value,
                dockerContentManager = newDockerContentManager(),
                containerService = newContainerService(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: CredentialRejectedException) {
            throw e
        } catch (ex: Exception) {
            logger.info { "Dockerfile validation failed unexpectedly for $instanceId: ${ex.message}" }
            TaskValidationOutcome.Rejected(RejectionReason.Unexpected(cause = ex))
        }

        handleDockerfileValidationOutcome(
            outcome = outcome,
            elapsedMs = timeMark.elapsedNow().inWholeMilliseconds,
            item = item,
            storage = storage,
            onValidationComplete = { completions += it },
            statsCollector = statsCollector,
            laterStages = laterStages,
        )
    }
    reportCompletions(completions, onValidationComplete)
    return true
}

private suspend fun validateDockerfile(
    validated: ExecutionValidatedTask,
    dockerContentManager: DockerContentManager,
    containerService: DockerContainerService,
): TaskValidationOutcome =
    when (val dockerfile = dockerContentManager.validate(validated.task, validated.report, containerService)) {
        is InvalidDockerfile -> TaskValidationOutcome.DockerfileValidationFailed(
            reason = "Docker file content could not be generated/validated: ${dockerfile.logs.joinToString("\n")}",
        )
        is ValidDockerfile -> {
            validated.task.tests = validated.report.tests
            validated.task.repository.environment = Environment(dockerFileContent = dockerfile.content)
            // An incomplete task can't be saved, and validating it again won't complete it.
            runCatching { validated.task.build() }.fold(
                onSuccess = { TaskValidationOutcome.Accepted },
                onFailure = { TaskValidationOutcome.DockerfileValidationFailed(reason = "The validated task is incomplete: ${it.message}") },
            )
        }
    }

private suspend fun handleDockerfileValidationOutcome(
    outcome: TaskValidationOutcome,
    elapsedMs: Long,
    item: SearchItem<ExecutionValidatedTask>,
    storage: ValidationStorage,
    onValidationComplete: suspend (TaskExecutionValidationResult) -> Unit,
    statsCollector: ExecutionStatsCollector,
    laterStages: LaterStageWork,
) {
    val validated = item.value
    val task = validated.task
    val instanceId = task.instanceId
    when (outcome) {
        // Only an unexpected failure is a rejection here, and another attempt may not hit it.
        is TaskValidationOutcome.Rejected -> retryOrFail(
            storage = storage,
            stage = ValidationStage.DOCKERFILE_VALIDATION,
            instanceId = instanceId,
            attempt = item.attempt,
            reason = outcome.reason,
            elapsedMs = elapsedMs,
            statsCollector = statsCollector,
            onValidationComplete = onValidationComplete,
        )
        is TaskValidationOutcome.DockerfileValidationFailed -> {
            logger.info { "Dockerfile for $instanceId is rejected: ${outcome.reason}" }
            statsCollector.recordValidation(instanceId, ValidationStage.DOCKERFILE_VALIDATION, elapsedMs, outcome)
            storage.reject(
                ValidationStage.DOCKERFILE_VALIDATION,
                task,
                ExecutionValidationMemoryStatus.Rejected(instanceId, validated.strategy(), comment = outcome.reason),
            )
            onValidationComplete(
                TaskExecutionValidationResult(taskId = instanceId, success = false, errorMessage = outcome.reason)
            )
        }
        is TaskValidationOutcome.Accepted -> {
            logger.info { acceptedDockerfileMessage(instanceId, laterStages) }
            statsCollector.recordValidation(instanceId, ValidationStage.DOCKERFILE_VALIDATION, elapsedMs, outcome)
            // Neither remembered as accepted nor marked SUCCESS here: the image bake does both once the task is in the dataset.
            // Not cancellable, so a cancellation can't stop it halfway through a move that writes twice, as on a local run.
            withContext(NonCancellable) {
                storage.moveToImageBake(
                    DockerfileValidatedTask(
                        task = task.build(),
                        isDockerInDocker = validated.report.baseImage.isDockerInDocker,
                        strategy = validated.strategy(),
                        buildSecrets = validated.report.actions.gitCredentialEnv(),
                    )
                )
            }
        }
        else -> error("Dockerfile validation does not produce $outcome")
    }
}

private fun ExecutionValidatedTask.strategy() =
    checkNotNull(task.strategy) { "A task the agent accepted must have a validation strategy set" }

private fun acceptedDockerfileMessage(instanceId: String, laterStages: LaterStageWork): String {
    val verdict = if (laterStages.validatesDockerfiles) "accepted" else "generated"
    val next = if (laterStages.bakesImages) "its image is queued for baking" else "$instanceId is queued for the dataset, no image is baked (image_saving NONE)"
    return "Dockerfile for $instanceId is $verdict; $next"
}
