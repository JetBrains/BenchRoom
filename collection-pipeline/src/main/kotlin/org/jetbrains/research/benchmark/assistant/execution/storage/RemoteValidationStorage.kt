package org.jetbrains.research.benchmark.assistant.execution.storage

import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.docker.action.gitCredentialEnv
import org.jetbrains.research.benchmark.assistant.execution.DockerfileValidatedTask
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidatedTask
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidationRuntimeReport
import org.jetbrains.research.benchmark.assistant.orchestrator.client.OrchestratorHttpClient
import org.jetbrains.research.benchmark.assistant.orchestrator.client.toSWETask
import org.jetbrains.research.benchmark.assistant.orchestrator.client.toSearchItem
import org.jetbrains.research.benchmark.assistant.orchestrator.client.toTaskInstance
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.storage.MAX_ATTEMPTS
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder

/**
 * The validation queue of a run the orchestrator drives. Each task is one row there, and the stage it waits for is
 * read from what the row holds: no report yet, execution validation; a report, Dockerfile validation; a report and a
 * Dockerfile, the image bake. So moving a task on is saving a stage's results, a verdict is one write on the row, and
 * a task a stopped run left behind is claimed again at its stage.
 *
 * An accepted task the orchestrator already holds under the run's strategy, from any collection, is completed with
 * those results before it reaches a worker, when the run reuses accepted tasks.
 */
class RemoteValidationStorage(private val tasks: RemoteTaskInstanceStorage) : ValidationStorage {

    constructor(batchId: String?, pipelineRunId: String, orchestratorClient: OrchestratorHttpClient) :
        this(RemoteTaskInstanceStorage(batchId, pipelineRunId, orchestratorClient))

    override suspend fun addFoundTasks(tasks: List<SWETaskBuilder>) = this.tasks.upload(tasks.map(::SearchItem))

    // Every found task validation hasn't finished, whatever stage it waits for
    override suspend fun countTasksWaitingForValidation(): Int = tasks.countPending()

    override suspend fun containsTask(taskInstanceId: String): Boolean = tasks.contains(taskInstanceId)

    override suspend fun claimForExecutionValidation(): SearchItem<SWETaskBuilder>? =
        claim(ValidationStage.EXECUTION_VALIDATION) { it.toSearchItem().value }

    override suspend fun claimForDockerfileValidation(): SearchItem<ExecutionValidatedTask>? =
        claim(ValidationStage.DOCKERFILE_VALIDATION) { ExecutionValidatedTask(it.toSearchItem().value, it.report()) }

    override suspend fun claimForImageBake(): SearchItem<DockerfileValidatedTask>? =
        claim(ValidationStage.IMAGE_BAKE) {
            val report = it.report()
            DockerfileValidatedTask(
                task = it.toSWETask(),
                isDockerInDocker = report.baseImage.isDockerInDocker,
                strategy = it.validationStrategy,
                buildSecrets = report.actions.gitCredentialEnv(),
            )
        }

    override suspend fun moveToDockerfileValidation(validated: ExecutionValidatedTask) {
        val report = validated.report
        tasks.saveStageResults(
            SearchItem(validated.task).toTaskInstance().copy(
                failToPass = report.failToPass,
                passToPass = report.passToPass,
                executionValidationReport = reportJson.encodeToJsonElement(ExecutionValidationRuntimeReport.serializer(), report),
            )
        )
    }

    // The update carries no report: the orchestrator keeps the one execution validation saved, which the bake reads.
    override suspend fun moveToImageBake(validated: DockerfileValidatedTask) =
        tasks.saveStageResults(validated.task.toTaskInstance().copy(validationStrategy = validated.strategy))

    override suspend fun accept(stage: ValidationStage, task: SWETask, strategy: ValidationStrategy?) {
        val accepted = acceptance(task, checkNotNull(strategy) { "${task.instanceId} has no validation strategy: a remote run validates every task it accepts" })
        tasks.recordOutcome(accepted, task.toTaskInstance())
    }

    override suspend fun reject(stage: ValidationStage, task: SWETaskBuilder, rejection: ExecutionValidationMemoryStatus.Rejected) =
        tasks.recordOutcome(rejection, SearchItem(task).toTaskInstance())

    override suspend fun fail(stage: ValidationStage, instanceId: String) = tasks.updateStatus(instanceId, TaskStatus.FAILED)

    // Counted from the claimed task's attempt, which the orchestrator keeps.
    override suspend fun recordFailedAttempt(stage: ValidationStage, instanceId: String, attempt: Int): Boolean {
        val attempts = attempt + 1
        val lastAttempt = attempts >= MAX_ATTEMPTS
        tasks.updateStatus(instanceId, if (lastAttempt) TaskStatus.FAILED else TaskStatus.PENDING, newAttemptNumber = attempts)
        return lastAttempt
    }

    override suspend fun putBack(stage: ValidationStage, instanceId: String) = tasks.updateStatus(instanceId, TaskStatus.PENDING)

    /** Claims the next row waiting for [stage], read as the value that stage works on. */
    private suspend fun <T> claim(stage: ValidationStage, read: (TaskInstance) -> T): SearchItem<T>? =
        tasks.claimNext(stage)?.let { SearchItem(read(it), attempt = it.attempt, status = it.status) }

    private fun TaskInstance.report(): ExecutionValidationRuntimeReport =
        reportJson.decodeFromJsonElement(
            ExecutionValidationRuntimeReport.serializer(),
            checkNotNull(executionValidationReport) { "$instanceId was claimed after execution validation but has no report" },
        )
}

// The JSON the stage queues use, which leaves out command outputs.
private val reportJson = Json { encodeDefaults = true }
