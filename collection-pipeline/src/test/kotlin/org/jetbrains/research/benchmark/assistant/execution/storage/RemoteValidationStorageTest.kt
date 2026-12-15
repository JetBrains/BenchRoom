package org.jetbrains.research.benchmark.assistant.execution.storage

import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.common.model.domain.Collection
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.execution.BaseImage
import org.jetbrains.research.benchmark.assistant.execution.DockerfileValidatedTask
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidatedTask
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidationRuntimeReport
import org.jetbrains.research.benchmark.assistant.orchestrator.client.ClaimResult
import org.jetbrains.research.benchmark.assistant.orchestrator.client.OrchestratorHttpClientImpl
import org.jetbrains.research.benchmark.assistant.orchestrator.client.PipelineRunSummary
import org.jetbrains.research.benchmark.assistant.orchestrator.client.TaskRemovedException
import org.jetbrains.research.benchmark.assistant.orchestrator.client.toTaskInstance
import org.jetbrains.research.benchmark.assistant.search.stage.storage.MAX_ATTEMPTS
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import java.io.IOException
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class RemoteValidationStorageTest {

    private val orchestratorClient = mockk<OrchestratorHttpClientImpl>()

    private fun storage(batchId: String? = BATCH_ID) =
        RemoteValidationStorage(batchId = batchId, pipelineRunId = PIPELINE_RUN_ID, orchestratorClient = orchestratorClient)

    @BeforeTest
    fun setUp() {
        coEvery { orchestratorClient.updateTaskInstanceStatus(any(), any(), any(), any(), any()) } just Runs
        coEvery { orchestratorClient.recordValidationOutcome(any(), any(), any(), any()) } just Runs
        coEvery { orchestratorClient.uploadTaskInstances(any(), any(), any()) } just Runs
        coEvery { orchestratorClient.saveStageResults(any(), any(), any()) } just Runs
        coEvery { orchestratorClient.getPipelineRun(PIPELINE_RUN_ID) } returns pipelineRun()
    }

    /** A storage that claimed [row] for [stage], as a stage does before it writes anything for the task. */
    private suspend fun claimed(stage: ValidationStage, row: TaskInstance = claimableRow()): RemoteValidationStorage {
        coEvery { orchestratorClient.claimNextTaskInstance(BATCH_ID, stage) } returns ClaimResult.Claimed(row)
        val storage = storage()
        when (stage) {
            ValidationStage.EXECUTION_VALIDATION -> assertNotNull(storage.claimForExecutionValidation())
            ValidationStage.DOCKERFILE_VALIDATION -> assertNotNull(storage.claimForDockerfileValidation())
            ValidationStage.IMAGE_BAKE -> assertNotNull(storage.claimForImageBake())
        }
        return storage
    }

    // --- found tasks ----------------------------------------------------------------------

    @Test
    fun `found tasks are uploaded to the run's collection as found by the run`() = runTest {
        storage().addFoundTasks(listOf(completedBuilder(changeId = "1"), completedBuilder(changeId = "2")))

        coVerify {
            orchestratorClient.uploadTaskInstances(
                collectionId = COLLECTION_ID,
                searchRunId = PIPELINE_RUN_ID,
                items = match { uploaded -> uploaded.map { it.changeId }.toSet() == setOf("1", "2") },
            )
        }
    }

    @Test
    fun `uploading found tasks fails when the pipeline run is missing`() = runTest {
        coEvery { orchestratorClient.getPipelineRun(PIPELINE_RUN_ID) } returns null

        assertFailsWith<IllegalStateException> { storage().addFoundTasks(listOf(completedBuilder())) }
    }

    @Test
    fun `the tasks waiting for validation are counted in the batch, whatever stage they wait for`() = runTest {
        coEvery { orchestratorClient.countTaskInstancesByBatchId(BATCH_ID, TaskStatus.PENDING) } returns 2

        assertEquals(2, storage().countTasksWaitingForValidation())
    }

    @Test
    fun `without a batch the tasks waiting for validation are counted in the collection`() = runTest {
        coEvery { orchestratorClient.countTaskInstancesByCollectionId(COLLECTION_ID, TaskStatus.PENDING) } returns 3

        assertEquals(3, storage(batchId = null).countTasksWaitingForValidation())
        coVerify(exactly = 0) { orchestratorClient.countTaskInstancesByBatchId(any(), any()) }
    }

    @Test
    fun `a failed count is not read as nothing waiting`() = runTest {
        coEvery { orchestratorClient.countTaskInstancesByBatchId(BATCH_ID, TaskStatus.PENDING) } throws IOException("orchestrator unreachable")

        assertFailsWith<IOException> { storage().countTasksWaitingForValidation() }
    }

    @Test
    fun `the dataset holds a task when the run's collection does`() = runTest {
        coEvery { orchestratorClient.isTaskInCollection(COLLECTION_ID, INSTANCE_ID) } returns true
        coEvery { orchestratorClient.isTaskInCollection(COLLECTION_ID, "other") } returns false

        assertTrue(storage().containsTask(INSTANCE_ID))
        assertFalse(storage().containsTask("other"))
    }

    // --- claims ---------------------------------------------------------------------------

    @Test
    fun `execution validation claims the next task of the batch waiting for it`() = runTest {
        coEvery { orchestratorClient.claimNextTaskInstance(BATCH_ID, ValidationStage.EXECUTION_VALIDATION) } returns
            ClaimResult.Claimed(taskInstanceItem("inst-1", status = TaskStatus.RUNNING))

        val claimed = assertNotNull(storage().claimForExecutionValidation())

        assertEquals("inst-1", claimed.value.instanceId)
        assertEquals(TaskStatus.RUNNING, claimed.status)
    }

    @Test
    fun `a claim returns null when no task waits`() = runTest {
        coEvery { orchestratorClient.claimNextTaskInstance(BATCH_ID, ValidationStage.EXECUTION_VALIDATION) } returns ClaimResult.NoPendingTasks

        assertNull(storage().claimForExecutionValidation())
    }

    @Test
    fun `a claim the orchestrator could not answer is an error, not an empty queue`() = runTest {
        coEvery { orchestratorClient.claimNextTaskInstance(BATCH_ID, ValidationStage.EXECUTION_VALIDATION) } returns
            ClaimResult.TransientError(message = "5xx from orchestrator")

        assertFailsWith<IOException> { storage().claimForExecutionValidation() }
    }

    @Test
    fun `a claim without a batch fails without reaching the orchestrator`() = runTest {
        assertFailsWith<IllegalStateException> { storage(batchId = null).claimForExecutionValidation() }

        coVerify(exactly = 0) { orchestratorClient.claimNextTaskInstance(any(), any()) }
    }

    @Test
    fun `Dockerfile validation claims a task waiting for it, with the report and strategy execution validation saved`() = runTest {
        val row = taskInstanceItem(status = TaskStatus.RUNNING).copy(executionValidationReport = reportJson(REPORT), validationStrategy = ValidationStrategy.BUILDABLE_CHECK)
        coEvery { orchestratorClient.claimNextTaskInstance(BATCH_ID, ValidationStage.DOCKERFILE_VALIDATION) } returns
            ClaimResult.Claimed(row)

        val claimed = assertNotNull(storage().claimForDockerfileValidation())

        assertEquals(INSTANCE_ID, claimed.value.task.instanceId)
        assertEquals(REPORT, claimed.value.report)
        assertEquals(ValidationStrategy.BUILDABLE_CHECK, claimed.value.task.strategy)
    }

    @Test
    fun `the bake claims a task waiting for it, with Docker in Docker from its report and the strategy it was accepted under`() = runTest {
        val row = completedBuilder().apply { repository.environment = Environment(dockerFileContent = "FROM base") }.build().toTaskInstance()
            .copy(status = TaskStatus.RUNNING, attempt = 1, executionValidationReport = reportJson(REPORT), validationStrategy = ValidationStrategy.SWE_BENCH)
        coEvery { orchestratorClient.claimNextTaskInstance(BATCH_ID, ValidationStage.IMAGE_BAKE) } returns
            ClaimResult.Claimed(row)

        val claimed = assertNotNull(storage().claimForImageBake())

        assertEquals("FROM base", claimed.value.task.repository.environment?.dockerFileContent)
        assertEquals(REPORT.baseImage.isDockerInDocker, claimed.value.isDockerInDocker)
        assertEquals(ValidationStrategy.SWE_BENCH, claimed.value.strategy)
        assertEquals(1, claimed.attempt)
    }

    // --- verdicts and tries ---------------------------------------------------------------

    @Test
    fun `an accepted task reaches the orchestrator in one request, with its results, its image and the clone url`() = runTest {
        val task = completedBuilder().apply { repository.environment = Environment("FROM ubuntu:22.04", imageUrl = "registry/image:latest") }.build()

        claimed(ValidationStage.IMAGE_BAKE).accept(ValidationStage.IMAGE_BAKE, task, ValidationStrategy.SWE_BENCH)

        coVerify(exactly = 1) {
            orchestratorClient.recordValidationOutcome(
                COLLECTION_ID,
                ExecutionValidationMemoryStatus.Accepted(INSTANCE_ID, ValidationStrategy.SWE_BENCH, task.tests, task.repository.environment!!),
                match { it.instanceId == INSTANCE_ID && it.imageUrl == "registry/image:latest" && it.url == "https://github.com/$OWNER/$REPO_NAME" },
                BATCH_ID,
            )
        }
        coVerify(exactly = 0) { orchestratorClient.updateTaskInstanceStatus(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a rejected task reaches the orchestrator with its strategy and reason`() = runTest {
        val rejection = ExecutionValidationMemoryStatus.Rejected(INSTANCE_ID, ValidationStrategy.BUILDABLE_CHECK, "no tests")

        claimed(ValidationStage.EXECUTION_VALIDATION).reject(ValidationStage.EXECUTION_VALIDATION, completedBuilder(), rejection)

        coVerify(exactly = 1) { orchestratorClient.recordValidationOutcome(COLLECTION_ID, rejection, match { it.instanceId == INSTANCE_ID }, BATCH_ID) }
    }

    @Test
    fun `failing a task and putting it back are one status write each, in the batch the worker claimed from`() = runTest {
        val storage = claimed(ValidationStage.IMAGE_BAKE)

        storage.fail(ValidationStage.IMAGE_BAKE, INSTANCE_ID)
        storage.putBack(ValidationStage.IMAGE_BAKE, INSTANCE_ID)

        coVerify(exactly = 1) { orchestratorClient.updateTaskInstanceStatus(COLLECTION_ID, INSTANCE_ID, BATCH_ID, TaskStatus.FAILED, null) }
        coVerify(exactly = 1) { orchestratorClient.updateTaskInstanceStatus(COLLECTION_ID, INSTANCE_ID, BATCH_ID, TaskStatus.PENDING, null) }
    }

    @Test
    fun `a write without a batch fails without reaching the orchestrator`() = runTest {
        assertFailsWith<IllegalStateException> { storage(batchId = null).fail(ValidationStage.IMAGE_BAKE, INSTANCE_ID) }

        coVerify(exactly = 0) { orchestratorClient.updateTaskInstanceStatus(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a task removed while its worker holds it drops the worker's writes without failing`() = runTest {
        coEvery { orchestratorClient.updateTaskInstanceStatus(any(), any(), any(), any(), any()) } throws TaskRemovedException("410 Gone")
        coEvery { orchestratorClient.recordValidationOutcome(any(), any(), any(), any()) } throws TaskRemovedException("410 Gone")
        coEvery { orchestratorClient.saveStageResults(any(), any(), any()) } throws TaskRemovedException("410 Gone")
        val storage = claimed(ValidationStage.EXECUTION_VALIDATION)
        val rejection = ExecutionValidationMemoryStatus.Rejected(INSTANCE_ID, ValidationStrategy.SWE_BENCH, "no tests")

        storage.recordFailedAttempt(ValidationStage.EXECUTION_VALIDATION, INSTANCE_ID, attempt = 0)
        storage.reject(ValidationStage.EXECUTION_VALIDATION, completedBuilder(), rejection)
        storage.moveToDockerfileValidation(ExecutionValidatedTask(completedBuilder(), REPORT))

        coVerify(exactly = 1) { orchestratorClient.updateTaskInstanceStatus(any(), any(), any(), any(), any()) }
        coVerify(exactly = 1) { orchestratorClient.recordValidationOutcome(any(), any(), any(), any()) }
        coVerify(exactly = 1) { orchestratorClient.saveStageResults(any(), any(), any()) }
    }

    @Test
    fun `a failed try fails the task after its last one`() = runTest {
        val lastAttempt = claimed(ValidationStage.EXECUTION_VALIDATION).recordFailedAttempt(ValidationStage.EXECUTION_VALIDATION, INSTANCE_ID, attempt = 2)

        assertTrue(lastAttempt)
        coVerify { orchestratorClient.updateTaskInstanceStatus(COLLECTION_ID, INSTANCE_ID, BATCH_ID, TaskStatus.FAILED, 3) }
    }

    @Test
    fun `a failed try puts the task back while it has tries left`() = runTest {
        val lastAttempt = claimed(ValidationStage.EXECUTION_VALIDATION).recordFailedAttempt(ValidationStage.EXECUTION_VALIDATION, INSTANCE_ID, attempt = 0)

        assertFalse(lastAttempt)
        coVerify { orchestratorClient.updateTaskInstanceStatus(COLLECTION_ID, INSTANCE_ID, BATCH_ID, TaskStatus.PENDING, 1) }
    }

    @Test
    fun `repeated unexpected failures use up the tries instead of looping forever`() = runTest {
        // Regression for the infinite loop: a task that keeps failing unexpectedly must eventually reach FAILED. That
        // only works if the attempt the worker saves on failure is read back on the next claim; the fake orchestrator
        // here keeps both and claims only PENDING tasks.
        var storedAttempt = 0
        var storedStatus = TaskStatus.PENDING
        coEvery { orchestratorClient.updateTaskInstanceStatus(COLLECTION_ID, INSTANCE_ID, BATCH_ID, any(), any()) } answers {
            storedStatus = arg(3)
            storedAttempt = arg<Int?>(4) ?: storedAttempt
        }
        coEvery { orchestratorClient.claimNextTaskInstance(BATCH_ID, ValidationStage.EXECUTION_VALIDATION) } answers {
            if (storedStatus != TaskStatus.PENDING) return@answers ClaimResult.NoPendingTasks
            storedStatus = TaskStatus.RUNNING
            ClaimResult.Claimed(taskInstanceItem(status = TaskStatus.RUNNING).copy(attempt = storedAttempt))
        }
        val storage = storage()

        val recordedStatuses = mutableListOf<TaskStatus>()
        // The cap only guards the test from hanging; the loop must end on its own well before.
        repeat(100) {
            val claimed = storage.claimForExecutionValidation() ?: return@repeat
            storage.recordFailedAttempt(ValidationStage.EXECUTION_VALIDATION, claimed.value.instanceId, claimed.attempt)
            recordedStatuses += storedStatus
        }

        assertEquals(MAX_ATTEMPTS, storedAttempt)
        assertEquals(listOf(TaskStatus.PENDING, TaskStatus.PENDING, TaskStatus.FAILED), recordedStatuses)
    }

    // --- moving on ------------------------------------------------------------------------

    @Test
    fun `moving a task to Dockerfile validation saves its tests, report and strategy in the batch the worker claimed from`() = runTest {
        val accepted = completedBuilder().apply { strategy = ValidationStrategy.SWE_BENCH }

        claimed(ValidationStage.EXECUTION_VALIDATION).moveToDockerfileValidation(ExecutionValidatedTask(accepted, REPORT))

        coVerify {
            orchestratorClient.saveStageResults(
                COLLECTION_ID,
                match {
                    it.instanceId == INSTANCE_ID && it.failToPass == REPORT.failToPass && it.executionValidationReport == reportJson(REPORT) &&
                        it.validationStrategy == ValidationStrategy.SWE_BENCH
                },
                BATCH_ID,
            )
        }
    }

    @Test
    fun `moving a task to the bake saves its Dockerfile and strategy and writes no status`() = runTest {
        val task = completedBuilder().apply { repository.environment = Environment(dockerFileContent = "FROM base") }.build()

        claimed(ValidationStage.DOCKERFILE_VALIDATION).moveToImageBake(DockerfileValidatedTask(task, isDockerInDocker = false, strategy = ValidationStrategy.SWE_BENCH))

        coVerify {
            orchestratorClient.saveStageResults(
                COLLECTION_ID,
                match { it.instanceId == INSTANCE_ID && it.dockerFileContent == "FROM base" && it.validationStrategy == ValidationStrategy.SWE_BENCH },
                BATCH_ID,
            )
        }
        coVerify(exactly = 0) { orchestratorClient.updateTaskInstanceStatus(any(), any(), any(), any(), any()) }
    }

    private companion object {
        const val BATCH_ID = "batch-123"
        const val PIPELINE_RUN_ID = "run-456"
        const val COLLECTION_ID = "col-789"
        const val OWNER = "owner"
        const val REPO_NAME = "repo"
        const val CHANGE_ID = "1"
        const val INSTANCE_ID = "${OWNER}_${REPO_NAME}-${CHANGE_ID}"
        const val BASE_COMMIT = "abc123"
        const val PATCH = "diff --git a/Foo.kt"
        const val PROBLEM_STATEMENT = "Fix the bug"
        val CREATED_AT = Instant.parse("2024-01-01T00:00:00Z")

        val REPORT = ExecutionValidationRuntimeReport(
            failToPass = listOf(TestSuite("FooTest", "gradle test --tests FooTest")),
            passToPass = emptyList(),
            actions = emptyList(),
            baseImage = BaseImage(tag = "base", dockerfileContent = "FROM ubuntu", isDockerInDocker = true),
            setupCommands = emptyMap(),
        )

        fun reportJson(report: ExecutionValidationRuntimeReport) =
            Json { encodeDefaults = true }.encodeToJsonElement(ExecutionValidationRuntimeReport.serializer(), report)

        fun pipelineRun() = PipelineRunSummary(
            id = PIPELINE_RUN_ID,
            collection = Collection(id = COLLECTION_ID, tag = "my-tag", ownerEmail = "tester@example.com", createdAt = CREATED_AT, updatedAt = CREATED_AT),
        )

        fun taskInstanceItem(instanceId: String = INSTANCE_ID, status: TaskStatus = TaskStatus.PENDING) = TaskInstance(
            instanceId = instanceId,
            status = status,
            changeId = CHANGE_ID,
            repo = "$OWNER/$REPO_NAME",
            baseCommit = BASE_COMMIT,
            patch = PATCH,
            problemStatement = PROBLEM_STATEMENT,
            createdAt = CREATED_AT,
        )

        /** A row any stage can claim: complete, with the results of the stages before the bake. */
        fun claimableRow() = completedBuilder().apply { repository.environment = Environment(dockerFileContent = "FROM base") }.build().toTaskInstance()
            .copy(status = TaskStatus.RUNNING, executionValidationReport = reportJson(REPORT), validationStrategy = ValidationStrategy.SWE_BENCH)

        fun completedBuilder(changeId: String = CHANGE_ID) = SWETaskBuilder(owner = OWNER, repoName = REPO_NAME, changeId = changeId).apply {
            problemContext = SWETask.ProblemContext(problemStatement = PROBLEM_STATEMENT, hintsText = null)
            tests = SWETask.Tests(failToPass = emptyList(), passToPass = emptyList())
            repository.commit = BASE_COMMIT
            repository.url = "https://github.com/$OWNER/$REPO_NAME"
            codeChange.codePatch = PATCH
            codeChange.testPatch = ""
            codeChange.createdAt = CREATED_AT
            codeChange.resolvingIssueIds = emptyList()
            codeChange.isCommit = false
        }
    }
}
