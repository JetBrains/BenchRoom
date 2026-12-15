package org.jetbrains.research.benchmark.assistant.execution

import org.jetbrains.research.benchmark.assistant.execution.storage.LocalValidationStorage
import org.jetbrains.research.benchmark.assistant.execution.storage.RemoteValidationStorage
import org.jetbrains.research.benchmark.assistant.search.stage.storage.MAX_ATTEMPTS
import org.jetbrains.research.benchmark.assistant.orchestrator.client.toTaskInstance
import org.jetbrains.research.benchmark.assistant.orchestrator.client.ClaimResult
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import kotlinx.serialization.json.Json
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.just
import java.io.IOException
import kotlin.test.assertFailsWith
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CompletableDeferred
import io.mockk.mockk
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.content.BakeResult
import org.jetbrains.research.benchmark.assistant.docker.content.ImageBaker
import org.jetbrains.research.benchmark.assistant.docker.content.ValidDockerfile
import org.jetbrains.research.benchmark.assistant.orchestrator.client.OrchestratorHttpClient
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.search.stage.storage.InMemorySearchStageStorage
import org.jetbrains.research.benchmark.assistant.tasks.JsonDatasetWriter
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.config.LocalConfigLoader
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The image bake on local file slots, with the image baker standing in for Docker.
 */
class ImageBakeStepTest : StageStepsTestBase() {
    @Test
    fun `a failed bake keeps the task out of the dataset and out of memory`() = runTest {
        queueTask()
        runExecutionValidation()
        runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("dockerfile")))

        runImageBake(FakeImageBaker(BakeResult.Failed("Container is unhealthy")))

        assertEquals(TaskStatus.FAILED, dockerfileValidated().single().status)
        assertEquals(TaskStatus.FAILED, taskInstances().single().status)
        assertTrue(storage.readSavedTasks().isEmpty())
        assertNull(memory.getStatus(INSTANCE_ID, ValidationStrategy.SWE_BENCH), "Only a task in the dataset is remembered as accepted")
        assertEquals(listOf(false), completed.map { it.success })
    }

    @Test
    fun `a failed bake on a remote run marks the task FAILED in the orchestrator`() = runTest {
        val orchestratorClient = orchestratorClient()

        runRemoteImageBake(orchestratorClient, FakeImageBaker(BakeResult.Failed("Container is unhealthy")))

        coVerify { orchestratorClient.updateTaskInstanceStatus(COLLECTION, INSTANCE_ID, CLAIMED_BATCH, TaskStatus.FAILED, null) }
    }

    @Test
    fun `a status write that fails is retried`() = runTest {
        val orchestratorClient = orchestratorClient()
        var calls = 0
        coEvery { orchestratorClient.updateTaskInstanceStatus(COLLECTION, INSTANCE_ID, CLAIMED_BATCH, TaskStatus.FAILED, null) } answers {
            when (++calls) {
                1, 2 -> throw IOException("Connection reset")
                else -> Unit
            }
        }

        runRemoteImageBake(orchestratorClient, FakeImageBaker(BakeResult.Failed("Container is unhealthy")))

        assertEquals(3, calls)
        assertEquals(listOf(false), completed.map { it.success })
    }

    @Test
    fun `a status write that never goes through stops the image bake instead of losing the outcome`() = runTest {
        val orchestratorClient = orchestratorClient()
        coEvery { orchestratorClient.updateTaskInstanceStatus(COLLECTION, INSTANCE_ID, CLAIMED_BATCH, any(), any()) } throws IOException("Orchestrator unreachable")

        assertFailsWith<IOException> {
            runRemoteImageBake(orchestratorClient, FakeImageBaker(BakeResult.Failed("Container is unhealthy")))
        }

        assertTrue(completed.isEmpty(), "An outcome that isn't stored is not reported")
    }

    private fun orchestratorClient() = mockk<OrchestratorHttpClient>().also {
        coEvery { it.getPipelineRun(RUN) } returns PIPELINE_RUN
        coEvery { it.updateTaskInstanceStatus(any(), any(), any(), any(), any()) } just Runs
        coEvery { it.recordValidationOutcome(any(), any(), any(), any()) } just Runs
    }

    /** Runs the image bake on a remote run's storage, whose orchestrator has [tasks] waiting for the bake. */
    private suspend fun runRemoteImageBake(
        orchestratorClient: OrchestratorHttpClient,
        imageBaker: ImageBaker,
        vararg tasks: SWETask = arrayOf(datasetTask(dockerfile = "FROM base")),
    ) {
        waitingForBake(orchestratorClient, *tasks)
        runImageBake(imageBaker, validationStorage = RemoteValidationStorage(batchId = "batch", pipelineRunId = RUN, orchestratorClient = orchestratorClient))
    }

    /** Makes the orchestrator hand out [tasks] to bake claims, as rows execution and Dockerfile validation finished. */
    private fun waitingForBake(orchestratorClient: OrchestratorHttpClient, vararg tasks: SWETask) {
        val report = Json { encodeDefaults = true }.encodeToJsonElement(
            ExecutionValidationRuntimeReport.serializer(),
            ExecutionValidationRuntimeReport(
                failToPass = FAIL_TO_PASS,
                passToPass = emptyList(),
                actions = emptyList(),
                baseImage = BaseImage(tag = "base", dockerfileContent = "FROM ubuntu", isDockerInDocker = false),
                setupCommands = emptyMap(),
            ),
        )
        val rows = tasks.map {
            val row = it.toTaskInstance().copy(status = TaskStatus.RUNNING, executionValidationReport = report, validationStrategy = ValidationStrategy.SWE_BENCH)
            ClaimResult.Claimed(row)
        }
        coEvery { orchestratorClient.claimNextTaskInstance("batch", ValidationStage.IMAGE_BAKE) } returnsMany rows + ClaimResult.NoPendingTasks
    }

    @Test
    fun `a baked task on a remote run reaches the orchestrator with its image URL, in the one write that completes it`() = runTest {
        val orchestratorClient = orchestratorClient()

        runRemoteImageBake(orchestratorClient, FakeImageBaker(BakeResult.Baked("registry/owner_repo-42:latest")))

        coVerify {
            orchestratorClient.recordValidationOutcome(
                COLLECTION,
                match { it is ExecutionValidationMemoryStatus.Accepted && it.environment.imageUrl == "registry/owner_repo-42:latest" },
                match { it.instanceId == INSTANCE_ID && it.imageUrl == "registry/owner_repo-42:latest" },
                CLAIMED_BATCH,
            )
        }
        coVerify(exactly = 0) { orchestratorClient.updateTaskInstanceStatus(any(), any(), any(), TaskStatus.SUCCESS, any()) }
    }

    @Test
    fun `a baked task is completed with its results in one outcome, which is also remembered`() = runTest {
        queueTask()
        val recording = OutcomeRecordingStorage(validation)

        runExecutionValidation(validationStorage = recording)
        runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("validated dockerfile")), validationStorage = recording)
        runImageBake(FakeImageBaker(BakeResult.Baked("registry/owner_repo-42:latest")), validationStorage = recording)

        val outcome = assertIs<ExecutionValidationMemoryStatus.Accepted>(recording.outcomes.single())
        assertEquals(ValidationStrategy.SWE_BENCH, outcome.validationStrategy)
        assertEquals(FAIL_TO_PASS, outcome.tests.failToPass)
        assertEquals("validated dockerfile", outcome.environment.dockerFileContent)
        assertEquals("registry/owner_repo-42:latest", outcome.environment.imageUrl)
        assertEquals(outcome, memory.getStatus(INSTANCE_ID, ValidationStrategy.SWE_BENCH))
    }

    @Test
    fun `a bake that passes after a failed one marks the task instance SUCCESS again`() = runTest {
        queueTask()
        runExecutionValidation()
        runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("dockerfile")))
        runImageBake(FakeImageBaker(BakeResult.Failed("Container is unhealthy")))
        assertEquals(TaskStatus.FAILED, taskInstances().single().status)
        val failedBake = dockerfileValidated().single()
        storage.updateItemStatus(StageDataSlot.DOCKERFILE_VALIDATED, failedBake, TaskStatus.PENDING, DockerfileValidatedTask.serializer())

        runImageBake(FakeImageBaker(BakeResult.Baked("registry/owner_repo-42:latest")))

        assertEquals(TaskStatus.SUCCESS, dockerfileValidated().single().status)
        assertEquals(TaskStatus.SUCCESS, taskInstances().single().status)
        assertEquals(INSTANCE_ID, storage.readSavedTasks().single().instanceId)
    }

    @Test
    fun `the image bake fails a task once its attempts are used up`() = runTest {
        queueTask()
        runExecutionValidation()
        runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("dockerfile")))

        runImageBake(FakeImageBaker(BakeResult.Baked(imageUrl = null), failuresBeforeResult = Int.MAX_VALUE))

        val failed = dockerfileValidated().single()
        assertEquals(TaskStatus.FAILED, failed.status)
        assertEquals(MAX_ATTEMPTS, failed.attempt)
        assertEquals(TaskStatus.FAILED, taskInstances().single().status)
        assertTrue(storage.readSavedTasks().isEmpty())
        assertEquals(listOf(false), completed.map { it.success })
    }

    @Test
    fun `a dataset write that keeps failing is retried, then fails only that task`() = runTest {
        queueTask(changeId = CHANGE_ID)
        queueTask(changeId = "43")
        datasetWriter.failingTask = INSTANCE_ID

        runAllStages(
            dockerContentManager = FakeDockerContentManager(ValidDockerfile("dockerfile")),
            imageBaker = FakeImageBaker(BakeResult.Baked("registry/image:latest")),
        )

        val bakeItems = dockerfileValidated().associate { it.value.task.instanceId to it.status }
        assertEquals(mapOf(INSTANCE_ID to TaskStatus.FAILED, "owner_repo-43" to TaskStatus.SUCCESS), bakeItems)
        assertEquals(
            mapOf(INSTANCE_ID to TaskStatus.FAILED, "owner_repo-43" to TaskStatus.SUCCESS),
            taskInstances().associate { it.value.instanceId to it.status },
        )
        assertEquals(listOf("owner_repo-43"), storage.readSavedTasks().map { it.instanceId })
        assertEquals(MAX_ATTEMPTS, datasetWriter.attempts.count { it == INSTANCE_ID })
        assertEquals(false, completed.single { it.taskId == INSTANCE_ID }.success)
    }

    @Test
    fun `a dataset write that fails once is retried, and the earlier tasks stay in the dataset`() = runTest {
        queueTask(changeId = "43")
        runAllStages(FakeDockerContentManager(ValidDockerfile("dockerfile")), FakeImageBaker(BakeResult.Baked("registry/image:latest")))
        queueTask(changeId = CHANGE_ID)
        datasetWriter.failuresBeforeWrite = 1

        runAllStages(FakeDockerContentManager(ValidDockerfile("dockerfile")), FakeImageBaker(BakeResult.Baked("registry/image:latest")))

        assertEquals(setOf("owner_repo-43", INSTANCE_ID), storage.readSavedTasks().map { it.instanceId }.toSet())
        assertEquals(TaskStatus.SUCCESS, taskInstances().single { it.value.instanceId == INSTANCE_ID }.status)
    }

    @Test
    fun `a failed memory store after the outcome write goes back to the image bake's queue and stops the run`() = runTest {
        queueTask()
        runExecutionValidation()
        runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("dockerfile")))
        memory.failuresBeforeSave = 1

        assertFailsWith<IOException> { runImageBake(FakeImageBaker(BakeResult.Baked("registry/image:latest"))) }

        assertEquals(1, storage.readSavedTasks().size)
        assertNull(memory.getStatus(INSTANCE_ID, ValidationStrategy.SWE_BENCH))
        assertEquals(TaskStatus.PENDING, dockerfileValidated().single().status)
        assertEquals(TaskStatus.SUCCESS, taskInstances().single().status, "The outcome is written together with the dataset entry")
    }

    @Test
    fun `a bake that keeps timing out fails that task and the next one is still baked`() = runTest {
        queueTask(changeId = CHANGE_ID)
        queueTask(changeId = "43")

        runAllStages(
            dockerContentManager = FakeDockerContentManager(ValidDockerfile("dockerfile")),
            imageBaker = TimingOutImageBaker(timingOutTask = INSTANCE_ID),
        )

        val timedOut = dockerfileValidated().single { it.value.task.instanceId == INSTANCE_ID }
        assertEquals(TaskStatus.FAILED, timedOut.status)
        assertEquals(MAX_ATTEMPTS, timedOut.attempt)
        assertEquals(TaskStatus.FAILED, taskInstances().single { it.value.instanceId == INSTANCE_ID }.status)
        assertEquals(listOf(false), completed.filter { it.taskId == INSTANCE_ID }.map { it.success })
        assertEquals(listOf("owner_repo-43"), storage.readSavedTasks().map { it.instanceId })
    }

    @Test
    fun `cancelling the run stops the image bake and puts its item back in the queue without counting a failed attempt`() = runTest {
        // In memory: unlike the file slots, its updates do not fail once the job is cancelled.
        val inMemoryStorage = InMemorySearchStageStorage()
        val inMemoryQueue = LocalValidationStorage(inMemoryStorage)
        inMemoryStorage.saveNewItems(
            StageDataSlot.DOCKERFILE_VALIDATED,
            listOf(SearchItem(DockerfileValidatedTask(datasetTask(dockerfile = "FROM base"), isDockerInDocker = false))),
            DockerfileValidatedTask.serializer(),
        )
        val bakeStarted = CompletableDeferred<Unit>()

        val imageBake = launch {
            imageBakeStep(
                storage = inMemoryQueue,
                memory = memory,
                onValidationComplete = { completed += it },
                statsCollector = stats,
                newImageBaker = {
                    object : ImageBaker {
                        override suspend fun bake(validated: DockerfileValidatedTask, containerService: DockerContainerService): BakeResult {
                            bakeStarted.complete(Unit)
                            awaitCancellation()
                        }
                    }
                },
                newContainerService = { mockk(relaxed = true) },
            )
        }
        bakeStarted.await()
        imageBake.cancelAndJoin()

        val interrupted = inMemoryStorage.readAllItemsInSlot(StageDataSlot.DOCKERFILE_VALIDATED, DockerfileValidatedTask.serializer()).single()
        assertEquals(TaskStatus.PENDING, interrupted.status)
        assertEquals(0, interrupted.attempt)
        assertTrue(completed.isEmpty())
    }

    @Test
    fun `tasks of an input dataset are baked without execution and Dockerfile validation`() = runTest {
        val inputDataset = tempDir.resolve("input-dataset.json")
        JsonDatasetWriter.write(datasetTask(dockerfile = "FROM base"), inputDataset)
        JsonDatasetWriter.write(datasetTask(changeId = "43", dockerfile = null), inputDataset)
        val agent = FakeAgent()
        val baker = FakeImageBaker(BakeResult.Baked("registry/owner_repo-42:latest"))

        queueDatasetForBake(inputDataset, storage, isDockerInDocker = true)
        runValidationStages(
            validationStageConfig = validationStageConfig(bakeInputDatasetPath = inputDataset.toString(), isDockerInDocker = true),
            storage = validation,
            memoryStorage = memory,
            searchProcessIsFinished = { true },
            onValidationComplete = { completed += it },
            statsCollector = stats,
            newExecutionValidator = { executionValidator(agent) },
            newDockerContentManager = { FakeDockerContentManager(ValidDockerfile("unused")) },
            newImageBaker = { baker },
            newContainerService = { mockk(relaxed = true) },
        )

        assertEquals(0, agent.calls)
        assertEquals(listOf(INSTANCE_ID), baker.baked.map { it.task.instanceId }, "A task without a Dockerfile is not baked")
        assertTrue(baker.baked.single().isDockerInDocker)
        assertEquals("registry/owner_repo-42:latest", storage.readSavedTasks().single().repository.environment?.imageUrl)
        assertNull(memory.getStatus(INSTANCE_ID, ValidationStrategy.SWE_BENCH), "A task validated elsewhere has no strategy to be remembered under")
    }

    @Test
    fun `a baked task the orchestrator fails to store goes back to the queue instead of failing`() = runTest {
        val orchestratorClient = orchestratorClient()
        coEvery { orchestratorClient.recordValidationOutcome(any(), any(), any(), any()) } throws IOException("Write failed after 3 attempt(s)")
        waitingForBake(orchestratorClient, datasetTask(dockerfile = "FROM base"))
        val remoteQueue = RemoteValidationStorage(batchId = "batch", pipelineRunId = RUN, orchestratorClient = orchestratorClient)

        assertFailsWith<IOException> {
            runImageBake(FakeImageBaker(BakeResult.Baked("registry/owner_repo-42:latest")), validationStorage = remoteQueue)
        }

        // Back in the bake's queue, with no attempt spent.
        coVerify { orchestratorClient.updateTaskInstanceStatus(COLLECTION, INSTANCE_ID, CLAIMED_BATCH, TaskStatus.PENDING, null) }
        coVerify(exactly = 0) { orchestratorClient.updateTaskInstanceStatus(any(), INSTANCE_ID, any(), TaskStatus.PENDING, 1) }
        assertTrue(completed.isEmpty())
    }

    @Test
    fun `a completion callback that fails does not put a baked task back in the queue`() = runTest {
        queueTask()
        runExecutionValidation()
        runDockerfileValidation(FakeDockerContentManager(ValidDockerfile("dockerfile")))

        assertFailsWith<IOException> {
            runImageBake(FakeImageBaker(BakeResult.Baked("registry/image:latest")), onValidationComplete = { throw IOException("Publishing failed") })
        }

        assertEquals(TaskStatus.SUCCESS, dockerfileValidated().single().status)
        assertEquals(listOf(INSTANCE_ID), datasetWriter.attempts)
    }

    @Test
    fun `a wrong image saving setup stops the run before any task is claimed`() = runTest {
        queueTask()
        var validatorsBuilt = 0

        val error = assertFailsWith<IllegalArgumentException> {
            executionProcess(
                validationStageConfig = LocalConfigLoader(Path.of("src/main/resources/config/default")).loadValidation(),
                storage = validation,
                memoryStorage = memory,
                searchProcessIsFinished = { true },
                onValidationComplete = { completed += it },
                statsCollector = stats,
                newExecutionValidator = { validatorsBuilt++; executionValidator(FakeAgent()) },
                newDockerContentManager = { FakeDockerContentManager(ValidDockerfile("FROM base")) },
                newImageBaker = { throw IllegalArgumentException("No Docker credential helper") },
            )
        }

        assertEquals("No Docker credential helper", error.message)
        assertEquals(0, validatorsBuilt)
        val queued = storage.readAllItemsInSlot(StageDataSlot.TASK_INSTANCES, SWETaskBuilder.serializer()).single()
        assertEquals(TaskStatus.PENDING, queued.status)
        assertEquals(0, queued.attempt)
        assertTrue(completed.isEmpty())
    }
}
