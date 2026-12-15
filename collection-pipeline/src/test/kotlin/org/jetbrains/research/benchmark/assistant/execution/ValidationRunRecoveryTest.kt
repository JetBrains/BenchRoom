package org.jetbrains.research.benchmark.assistant.execution

import org.jetbrains.research.benchmark.assistant.execution.storage.ValidationStorage
import org.jetbrains.research.benchmark.assistant.execution.storage.RemoteValidationStorage
import org.jetbrains.research.benchmark.assistant.execution.storage.LocalValidationStorage
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgent
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationMemoryStorage
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgentResult
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.InMemoryValidationMemory
import org.jetbrains.research.benchmark.assistant.common.model.domain.Collection
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.config.LocalConfigLoader
import org.jetbrains.research.benchmark.assistant.config.ValidationStageConfig
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.content.BakeResult
import org.jetbrains.research.benchmark.assistant.docker.content.DockerContentManager
import org.jetbrains.research.benchmark.assistant.docker.content.ImageBaker
import org.jetbrains.research.benchmark.assistant.docker.content.ImageBakerImpl
import org.jetbrains.research.benchmark.assistant.docker.imagesave.NoOpImageSaver
import org.jetbrains.research.benchmark.assistant.docker.content.InvalidDockerfile
import org.jetbrains.research.benchmark.assistant.docker.content.ValidDockerfile
import org.jetbrains.research.benchmark.assistant.docker.content.ValidatedDockerfile
import org.jetbrains.research.benchmark.assistant.orchestrator.client.ClaimResult
import org.jetbrains.research.benchmark.assistant.orchestrator.client.OrchestratorHttpClient
import org.jetbrains.research.benchmark.assistant.orchestrator.client.PipelineRunSummary
import org.jetbrains.research.benchmark.assistant.orchestrator.client.TaskRemovedException
import org.jetbrains.research.benchmark.assistant.orchestrator.client.toTaskInstance
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.search.stage.storage.FileSystemSearchStageStorage
import org.jetbrains.research.benchmark.assistant.statistics.NoopExecutionStatsCollector
import org.jetbrains.research.benchmark.assistant.dataset.AtomicJsonDatasetWriter
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

/**
 * A run that stops between stages, through the production launcher. On remote runs a task between stages is the
 * orchestrator's row waiting for the next stage, so the next claim for that stage resumes it; on local runs the file
 * queues keep it.
 */
class ValidationRunRecoveryTest {

    @TempDir
    lateinit var tempDir: Path

    private val orchestrator = FakeOrchestrator()

    @Test
    fun `a task whose Dockerfile is being validated goes back to the queue when the run is cancelled`() = runTest {
        orchestrator.queue("1", "2")
        val dockerfileValidationStarted = CompletableDeferred<Unit>()

        val run = launch {
            runStages(
                remoteStorage(),
                dockerContentManager = object : DockerContentManager {
                    override suspend fun validate(task: SWETaskBuilder, report: ExecutionValidationRuntimeReport, containerService: DockerContainerService): ValidatedDockerfile {
                        dockerfileValidationStarted.complete(Unit)
                        awaitCancellation()
                    }
                },
            )
        }
        dockerfileValidationStarted.await()
        run.cancelAndJoin()

        assertEquals(mapOf(id("1") to TaskStatus.PENDING), orchestrator.statuses)
        assertEquals(listOf(id("1")), orchestrator.claimed, "Execution validation must not claim another task while Dockerfile validation holds one")
    }

    @Test
    fun `a cancellation thrown by Dockerfile validation stops the run and puts the task back in the queue`() = runTest {
        orchestrator.queue("1", "2")

        assertFailsWith<CancellationException> {
            runStages(
                remoteStorage(),
                dockerContentManager = object : DockerContentManager {
                    override suspend fun validate(task: SWETaskBuilder, report: ExecutionValidationRuntimeReport, containerService: DockerContainerService): ValidatedDockerfile =
                        throw CancellationException("Validation timed out")
                },
            )
        }

        assertEquals(mapOf(id("1") to TaskStatus.PENDING), orchestrator.statuses)
        assertEquals(listOf(id("1")), orchestrator.claimed)
    }

    @Test
    fun `a rejected credential during execution validation stops the run without using up the task's try`() = runTest {
        orchestrator.queue("1", "2")
        val rejectingAgent = object : ExecutionValidationAgent {
            override suspend fun execute(container: DockerContainer, taskBuilder: SWETaskBuilder, setupCommands: Map<String, List<String>>?) =
                throw CredentialRejectedException("The provider rejected the access token (PROVIDER_TOKEN)")
        }

        assertFailsWith<CredentialRejectedException> { runStages(remoteStorage(), agent = rejectingAgent) }

        assertEquals(mapOf(id("1") to TaskStatus.PENDING), orchestrator.statuses)
        assertEquals(listOf(id("1")), orchestrator.claimed)
    }

    @Test
    fun `a rejected credential during Dockerfile validation stops the run and puts the task back in the queue`() = runTest {
        orchestrator.queue("1", "2")

        assertFailsWith<CredentialRejectedException> {
            runStages(
                remoteStorage(),
                dockerContentManager = object : DockerContentManager {
                    override suspend fun validate(task: SWETaskBuilder, report: ExecutionValidationRuntimeReport, containerService: DockerContainerService): ValidatedDockerfile =
                        throw CredentialRejectedException("LiteLLM rejected the LiteLLM token (LITELLM_API_KEY)")
                },
            )
        }

        assertEquals(mapOf(id("1") to TaskStatus.PENDING), orchestrator.statuses)
        assertEquals(listOf(id("1")), orchestrator.claimed)
    }

    @Test
    fun `a task queued for Dockerfile validation goes back to the queue when the run stops before it is claimed`() = runTest {
        orchestrator.queue("1")
        val remote = remoteStorage()
        val claimFails = object : ValidationStorage by remote {
            override suspend fun claimForDockerfileValidation(): SearchItem<ExecutionValidatedTask>? {
                if (orchestrator.claimed.isNotEmpty()) throw IOException("Storage unreachable")
                return remote.claimForDockerfileValidation()
            }
        }

        assertFailsWith<IOException> { runStages(claimFails) }

        assertEquals(mapOf(id("1") to TaskStatus.PENDING), orchestrator.statuses)
    }

    @Test
    fun `a task whose image is being baked goes back to the queue when the run is cancelled`() = runTest {
        orchestrator.queue("1", "2")
        val bakeStarted = CompletableDeferred<Unit>()

        val run = launch {
            runStages(
                remoteStorage(),
                imageBaker = object : ImageBaker {
                    override suspend fun bake(validated: DockerfileValidatedTask, containerService: DockerContainerService): BakeResult {
                        bakeStarted.complete(Unit)
                        awaitCancellation()
                    }
                },
            )
        }
        bakeStarted.await()
        run.cancelAndJoin()

        assertEquals(mapOf(id("1") to TaskStatus.PENDING), orchestrator.statuses)
        assertEquals(listOf(id("1")), orchestrator.claimed, "Execution validation must not claim another task while the image bake holds one")
    }

    @Test
    fun `a task queued for the image bake goes back to the queue when the run stops before it is claimed`() = runTest {
        orchestrator.queue("1")
        val remote = remoteStorage()
        val claimFails = object : ValidationStorage by remote {
            override suspend fun claimForImageBake(): SearchItem<DockerfileValidatedTask>? {
                if (orchestrator.claimed.isNotEmpty()) throw IOException("Storage unreachable")
                return remote.claimForImageBake()
            }
        }

        assertFailsWith<IOException> { runStages(claimFails) }

        assertEquals(mapOf(id("1") to TaskStatus.PENDING), orchestrator.statuses)
    }

    @Test
    fun `a remote run saves the execution result before Dockerfile validation, and a rerun resumes there without the agent`() = runTest {
        orchestrator.queue("1")
        stopRemoteRunDuringDockerfileValidation()

        val saved = orchestrator.rows.getValue(id("1"))
        assertEquals(listOf("CalculatorTest"), saved.failToPass?.map { it.name })
        assertNull(saved.dockerFileContent)
        assertNotNull(saved.executionValidationReport)

        orchestrator.queue("1")
        val agent = CountingAgent()
        val reports = mutableListOf<ExecutionValidationRuntimeReport>()
        runStages(
            remoteStorage(),
            agent = agent,
            dockerContentManager = object : DockerContentManager {
                override suspend fun validate(task: SWETaskBuilder, report: ExecutionValidationRuntimeReport, containerService: DockerContainerService): ValidatedDockerfile {
                    reports += report
                    return ValidDockerfile("dockerfile")
                }
            },
        )

        assertEquals(0, agent.calls, "The agent ran again for a task whose execution result was saved")
        assertEquals(listOf("CalculatorTest"), reports.single().failToPass.map { it.name }, "Dockerfile validation did not run once")
        assertEquals(TaskStatus.SUCCESS, orchestrator.statuses[id("1")])
        assertEquals("registry/${id("1")}:latest", orchestrator.rows.getValue(id("1")).imageUrl)
    }

    @Test
    fun `a remote run saves the Dockerfile before the image bake, and a rerun resumes at the bake`() = runTest {
        orchestrator.queue("1")
        stopRemoteRunDuringBake()

        assertEquals("dockerfile", orchestrator.rows.getValue(id("1")).dockerFileContent)

        orchestrator.queue("1")
        val agent = CountingAgent()
        var dockerfileValidations = 0
        val baked = mutableListOf<DockerfileValidatedTask>()
        runStages(
            remoteStorage(),
            agent = agent,
            dockerContentManager = object : DockerContentManager {
                override suspend fun validate(task: SWETaskBuilder, report: ExecutionValidationRuntimeReport, containerService: DockerContainerService): ValidatedDockerfile {
                    dockerfileValidations++
                    return ValidDockerfile("dockerfile")
                }
            },
            imageBaker = object : ImageBaker {
                override suspend fun bake(validated: DockerfileValidatedTask, containerService: DockerContainerService): BakeResult {
                    baked += validated
                    return BakeResult.Baked("registry/${validated.task.instanceId}:latest")
                }
            },
        )

        assertEquals(0, agent.calls)
        assertEquals(0, dockerfileValidations, "The Dockerfile was validated again although it was saved")
        assertEquals("dockerfile", baked.single().task.repository.environment?.dockerFileContent)
        assertEquals(TaskStatus.SUCCESS, orchestrator.statuses[id("1")])
    }

    @Test
    fun `a remote task with no saved results goes through every stage`() = runTest {
        orchestrator.queue("1")
        val agent = CountingAgent()

        runStages(remoteStorage(), agent = agent)

        assertEquals(1, agent.calls)
        assertEquals(TaskStatus.SUCCESS, orchestrator.statuses[id("1")])
    }

    private suspend fun TestScope.stopRemoteRunDuringDockerfileValidation() {
        val validating = CompletableDeferred<Unit>()
        val run = launch {
            runStages(
                remoteStorage(),
                dockerContentManager = object : DockerContentManager {
                    override suspend fun validate(task: SWETaskBuilder, report: ExecutionValidationRuntimeReport, containerService: DockerContainerService): ValidatedDockerfile {
                        validating.complete(Unit)
                        awaitCancellation()
                    }
                },
            )
        }
        validating.await()
        run.cancelAndJoin()
        assertEquals(TaskStatus.PENDING, orchestrator.statuses[id("1")])
    }

    private suspend fun TestScope.stopRemoteRunDuringBake() {
        val baking = CompletableDeferred<Unit>()
        val run = launch {
            runStages(
                remoteStorage(),
                imageBaker = object : ImageBaker {
                    override suspend fun bake(validated: DockerfileValidatedTask, containerService: DockerContainerService): BakeResult {
                        baking.complete(Unit)
                        awaitCancellation()
                    }
                },
            )
        }
        baking.await()
        run.cancelAndJoin()
        assertEquals(TaskStatus.PENDING, orchestrator.statuses[id("1")])
    }

    @Test
    fun `a remote task stopped at Dockerfile validation finishes without a bake when the rerun saves no image`() = runTest {
        orchestrator.queue("1")
        stopRemoteRunDuringDockerfileValidation()

        orchestrator.queue("1")
        val agent = CountingAgent()
        val dockerfileValidator = CountingDockerContentManager()
        val containerService = mockk<DockerContainerService>(relaxed = true)
        runStages(remoteStorage(), agent = agent, dockerContentManager = dockerfileValidator, imageBaker = bakingDisabled(), containerService = containerService)

        assertEquals(0, agent.calls, "The agent ran again for a task whose execution result was saved")
        assertEquals(1, dockerfileValidator.calls, "The remaining stage did not run")
        assertNoImageBuilt(containerService)
        assertEquals(TaskStatus.SUCCESS, orchestrator.statuses[id("1")])
        assertEquals("dockerfile", orchestrator.rows.getValue(id("1")).dockerFileContent)
        assertNull(orchestrator.rows.getValue(id("1")).imageUrl)
    }

    @Test
    fun `a remote task stopped at the bake finishes without one when the rerun saves no image`() = runTest {
        orchestrator.queue("1")
        stopRemoteRunDuringBake()

        orchestrator.queue("1")
        val agent = CountingAgent()
        val dockerfileValidator = CountingDockerContentManager()
        val containerService = mockk<DockerContainerService>(relaxed = true)
        runStages(remoteStorage(), agent = agent, dockerContentManager = dockerfileValidator, imageBaker = bakingDisabled(), containerService = containerService)

        assertEquals(0, agent.calls)
        assertEquals(0, dockerfileValidator.calls, "The Dockerfile was validated again although it was saved")
        assertNoImageBuilt(containerService)
        assertEquals(TaskStatus.SUCCESS, orchestrator.statuses[id("1")])
        assertNull(orchestrator.rows.getValue(id("1")).imageUrl)
    }

    @Test
    fun `a local task stopped at the bake finishes without one when the rerun saves no image`() = runTest {
        queueLocally("1")
        val baking = CompletableDeferred<Unit>()
        val stopped = launch {
            runStages(
                localValidation(),
                imageBaker = object : ImageBaker {
                    override suspend fun bake(validated: DockerfileValidatedTask, containerService: DockerContainerService): BakeResult {
                        baking.complete(Unit)
                        awaitCancellation()
                    }
                },
            )
        }
        baking.await()
        stopped.cancelAndJoin()

        val agent = CountingAgent()
        val dockerfileValidator = CountingDockerContentManager()
        val containerService = mockk<DockerContainerService>(relaxed = true)
        runStages(localValidation(), agent = agent, dockerContentManager = dockerfileValidator, imageBaker = bakingDisabled(), containerService = containerService)

        assertEquals(0, agent.calls)
        assertEquals(0, dockerfileValidator.calls)
        assertNoImageBuilt(containerService)
        assertEquals(TaskStatus.SUCCESS, localTask().status)
        assertEquals(TaskStatus.SUCCESS, localBakeItem().status)
    }

    /** The baker a run with image saving NONE builds. */
    private fun bakingDisabled() = ImageBakerImpl(NoOpImageSaver)

    private fun assertNoImageBuilt(containerService: DockerContainerService) {
        coVerify(exactly = 0) { containerService.buildImage(any(), any()) }
        coVerify(exactly = 0) { containerService.startBakeContainer(any()) }
    }

    private class CountingDockerContentManager : DockerContentManager {
        var calls = 0

        override suspend fun validate(task: SWETaskBuilder, report: ExecutionValidationRuntimeReport, containerService: DockerContainerService): ValidatedDockerfile {
            calls++
            return ValidDockerfile("dockerfile")
        }
    }

    @Test
    fun `a failed write after the dataset write leaves one published task once a second run recovers it`() = runTest {
        orchestrator.queue("1")
        val memory = FailingOnceMemory()

        assertFailsWith<IOException> { runStages(remoteStorage(), memory = memory) }

        assertEquals(TaskStatus.PENDING, orchestrator.statuses[id("1")])
        assertNull(memory.getStatus(id("1"), ValidationStrategy.SWE_BENCH))

        orchestrator.queue("1")
        runStages(remoteStorage(), memory = memory)

        assertEquals(TaskStatus.SUCCESS, orchestrator.statuses[id("1")])
        assertEquals(listOf(id("1")), orchestrator.savedTasks.keys.toList(), "Exactly one complete task is published")
        assertIs<ExecutionValidationMemoryStatus.Accepted>(memory.getStatus(id("1"), ValidationStrategy.SWE_BENCH))
    }

    @Test
    fun `the result of a task removed from its collection while it was validated is dropped, and the run goes on`() = runTest {
        orchestrator.queue("1", "2")
        orchestrator.removed += id("1")

        runStages(remoteStorage())

        assertEquals(listOf(id("1"), id("2")), orchestrator.claimed)
        assertEquals(listOf(id("2")), orchestrator.savedTasks.keys.toList())
    }

    @Test
    fun `a final status write that fails stops the run and puts the task back in the queue`() = runTest {
        orchestrator.queue("1")
        orchestrator.failingStatus = TaskStatus.FAILED

        assertFailsWith<IOException> {
            runStages(
                remoteStorage(),
                dockerContentManager = object : DockerContentManager {
                    override suspend fun validate(task: SWETaskBuilder, report: ExecutionValidationRuntimeReport, containerService: DockerContainerService) =
                        InvalidDockerfile("dockerfile", logs = listOf("F2P passed before the fix"))
                },
            )
        }

        assertEquals(TaskStatus.PENDING, orchestrator.statuses[id("1")])
    }

    @Test
    fun `a local run that stops leaves the task in the bake queue, and the next run finishes it without the agent`() = runTest {
        val memory = FailingOnceMemory()
        queueLocally("1")

        assertFailsWith<IOException> { runStages(localValidation(), memory = memory) }

        assertEquals(TaskStatus.PENDING, localBakeItem().status)
        assertNextRunFinishesIt(memory)
    }

    @Test
    fun `a task whose claim is cancelled after it reached the file is put back by the next run, which finishes it`() = runTest {
        val local = localValidation()
        queueLocally("1")
        var cancelled = false
        val claimCancelledOnReturn = object : ValidationStorage by local {
            override suspend fun claimForDockerfileValidation(): SearchItem<ExecutionValidatedTask>? {
                val item = local.claimForDockerfileValidation()
                if (item != null && !cancelled) {
                    cancelled = true
                    throw CancellationException("Cancelled as the claim returned")
                }
                return item
            }
        }

        assertFailsWith<CancellationException> { runStages(claimCancelledOnReturn) }

        assertEquals(TaskStatus.RUNNING, localDockerfileValidationItem().status, "Nothing put the claimed task back before the run stopped")
        assertNextRunFinishesIt(InMemoryValidationMemory())
    }

    @Test
    fun `a resumed task is RUNNING while its Dockerfile is validated, waits there if that is cancelled, and is SUCCESS once done`() = runTest {
        queueLocally("1")
        suspend fun stopDuringDockerfileValidation() {
            val validating = CompletableDeferred<Unit>()
            val run = launch {
                runStages(
                    localValidation(),
                    dockerContentManager = object : DockerContentManager {
                        override suspend fun validate(task: SWETaskBuilder, report: ExecutionValidationRuntimeReport, containerService: DockerContainerService): ValidatedDockerfile {
                            validating.complete(Unit)
                            awaitCancellation()
                        }
                    },
                )
            }
            validating.await()
            assertEquals(TaskStatus.RUNNING, localTask().status)
            run.cancelAndJoin()
        }
        stopDuringDockerfileValidation()

        stopDuringDockerfileValidation()

        assertEquals(TaskStatus.PENDING, localDockerfileValidationItem().status)
        assertNextRunFinishesIt(InMemoryValidationMemory())
    }

    @Test
    fun `a resumed task is RUNNING while its image is baked, waits there if that is cancelled, and is SUCCESS once done`() = runTest {
        val memory = FailingOnceMemory()
        queueLocally("1")
        assertFailsWith<IOException> { runStages(localValidation(), memory = memory) }
        val baking = CompletableDeferred<Unit>()

        val resumed = launch {
            runStages(
                localValidation(),
                memory = memory,
                imageBaker = object : ImageBaker {
                    override suspend fun bake(validated: DockerfileValidatedTask, containerService: DockerContainerService): BakeResult {
                        baking.complete(Unit)
                        awaitCancellation()
                    }
                },
            )
        }
        baking.await()
        assertEquals(TaskStatus.RUNNING, localTask().status)
        resumed.cancelAndJoin()

        assertEquals(TaskStatus.PENDING, localBakeItem().status)
        assertNextRunFinishesIt(memory)
    }

    /** A second run on the same files, as after a restart, finishes the task from the stage it was at, without the agent. */
    private suspend fun assertNextRunFinishesIt(memory: ExecutionValidationMemoryStorage) {
        val agent = CountingAgent()

        runStages(localValidation(), memory = memory, agent = agent)

        assertEquals(0, agent.calls, "The agent ran again for a task that already passed it")
        assertEquals(TaskStatus.SUCCESS, localTask().status)
        assertEquals(TaskStatus.SUCCESS, localDockerfileValidationItem().status)
        assertEquals(TaskStatus.SUCCESS, localBakeItem().status)
    }

    private fun localStorage() = FileSystemSearchStageStorage(
        datasetPath = tempDir.resolve("dataset.json"),
        slotPaths = StageDataSlot.entries.associateWith { tempDir.resolve("${it.name.lowercase()}.json") },
        datasetWriter = AtomicJsonDatasetWriter,
    )

    private suspend fun queueLocally(vararg changeIds: String) =
        localStorage().saveNewItems(StageDataSlot.TASK_INSTANCES, changeIds.map { SearchItem(taskBuilder(it)) }, SWETaskBuilder.serializer())

    private suspend fun localTask() = localStorage().readAllItemsInSlot(StageDataSlot.TASK_INSTANCES, SWETaskBuilder.serializer()).single()

    private suspend fun localDockerfileValidationItem() =
        localStorage().readAllItemsInSlot(StageDataSlot.EXECUTION_VALIDATED, ExecutionValidatedTask.serializer()).single()

    private suspend fun localBakeItem() =
        localStorage().readAllItemsInSlot(StageDataSlot.DOCKERFILE_VALIDATED, DockerfileValidatedTask.serializer()).single()

    private fun remoteStorage() = RemoteValidationStorage(batchId = BATCH, pipelineRunId = RUN, orchestratorClient = orchestrator.client)

    /** Validation storage over the run's files, as a new local run opens them. */
    private fun localValidation() = LocalValidationStorage(localStorage())

    private suspend fun runStages(
        storage: ValidationStorage,
        memory: ExecutionValidationMemoryStorage = InMemoryValidationMemory(),
        agent: ExecutionValidationAgent = AcceptingAgent,
        dockerContentManager: DockerContentManager = object : DockerContentManager {
            override suspend fun validate(task: SWETaskBuilder, report: ExecutionValidationRuntimeReport, containerService: DockerContainerService) =
                ValidDockerfile("dockerfile")
        },
        imageBaker: ImageBaker = object : ImageBaker {
            override suspend fun bake(validated: DockerfileValidatedTask, containerService: DockerContainerService) =
                BakeResult.Baked("registry/${validated.task.instanceId}:latest")
        },
        containerService: DockerContainerService = mockk(relaxed = true),
    ) = runValidationStages(
        validationStageConfig = validationStageConfig(),
        storage = storage,
        memoryStorage = memory,
        searchProcessIsFinished = { true },
        onValidationComplete = {},
        statsCollector = NoopExecutionStatsCollector,
        newExecutionValidator = { executionValidator(agent, memory) },
        newDockerContentManager = { dockerContentManager },
        newImageBaker = { imageBaker },
        newContainerService = { containerService },
    )

    private fun executionValidator(agent: ExecutionValidationAgent, memory: ExecutionValidationMemoryStorage) = ExecutionValidator(
        dockerConfig = mockedContainerDockerConfig,
        containerService = mockk<DockerContainerService>(relaxed = true),
        executionValidationAgent = agent,
        executionValidationConfig = mockedExecutionValidationConfig(),
        memory = memory,
    )

    private suspend fun validationStageConfig(): ValidationStageConfig {
        val default = LocalConfigLoader(Path.of("src/main/resources/config/default")).loadValidation()
        return default.copy(params = default.params.copy(maxTasksToValidate = Int.MAX_VALUE))
    }

    /** Hands out the queued tasks and records what the run writes back, as the orchestrator would. */
    private class FakeOrchestrator {
        /** Rows in the order they were queued, as the orchestrator's claims would find them. */
        val rows = linkedMapOf<String, TaskInstance>()
        val statuses = mutableMapOf<String, TaskStatus>()
        val savedTasks = mutableMapOf<String, String>()
        /** The tasks execution validation claimed, in order. */
        val claimed = mutableListOf<String>()
        var failingStatus: TaskStatus? = null
        val removed = mutableSetOf<String>()

        val client = mockk<OrchestratorHttpClient>().also { client ->
            coEvery { client.getPipelineRun(RUN) } returns PipelineRunSummary(RUN, Collection(COLLECTION, "tag", "owner", Instant.DISTANT_PAST, Instant.DISTANT_PAST))
            coEvery { client.claimNextTaskInstance(BATCH, any()) } coAnswers {
                val stage = secondArg<ValidationStage>()
                val next = rows.values.firstOrNull { it.status == TaskStatus.PENDING && it.waitsFor() == stage }
                if (next == null) {
                    ClaimResult.NoPendingTasks
                } else {
                    setStatus(next.instanceId, TaskStatus.RUNNING)
                    if (stage == ValidationStage.EXECUTION_VALIDATION) claimed += next.instanceId
                    ClaimResult.Claimed(rows.getValue(next.instanceId))
                }
            }
            coEvery { client.updateTaskInstanceStatus(COLLECTION, any(), any(), any(), any()) } answers {
                assertEquals(BATCH, thirdArg<String>(), "A write names the batch its task was claimed from")
                if (arg<TaskStatus>(3) == failingStatus) throw IOException("Write failed after 3 attempt(s)")
                setStatus(secondArg(), arg(3), arg(4))
            }
            coEvery { client.recordValidationOutcome(COLLECTION, any(), any(), any()) } answers {
                val outcome = secondArg<ExecutionValidationMemoryStatus>()
                assertEquals(BATCH, arg<String>(3), "A write names the batch its task was claimed from")
                if (outcome.taskInstanceId in removed) throw TaskRemovedException("410 Gone")
                val accepted = outcome is ExecutionValidationMemoryStatus.Accepted
                val status = if (accepted) TaskStatus.SUCCESS else TaskStatus.FAILED
                if (status == failingStatus) throw IOException("Write failed after 3 attempt(s)")
                // As the orchestrator: an acceptance saves the task, a rejection clears its results.
                val row = rows.getValue(outcome.taskInstanceId)
                rows[outcome.taskInstanceId] = if (accepted) {
                    thirdArg<TaskInstance>().copy(executionValidationReport = row.executionValidationReport, validationStrategy = outcome.validationStrategy)
                } else {
                    row.copy(executionValidationReport = null, dockerFileContent = null, validationStrategy = outcome.validationStrategy)
                }
                setStatus(outcome.taskInstanceId, status)
                if (accepted) savedTasks[outcome.taskInstanceId] = "saved"
            }
            coEvery { client.saveStageResults(COLLECTION, any(), any()) } answers {
                val update = secondArg<TaskInstance>()
                assertEquals(BATCH, thirdArg<String>(), "A write names the batch its task was claimed from")
                save(update)
                setStatus(update.instanceId, TaskStatus.PENDING, attempt = 0)
            }
        }

        /** Queues the tasks, keeping what earlier runs saved on the ones queued before. */
        fun queue(vararg changeIds: String) {
            changeIds.forEach { changeId ->
                val task = taskBuilder(changeId)
                rows.getOrPut(task.instanceId) { SearchItem(task).toTaskInstance() }
                setStatus(task.instanceId, TaskStatus.PENDING)
                statuses.remove(task.instanceId)
            }
        }

        private fun setStatus(instanceId: String, status: TaskStatus, attempt: Int? = null) {
            statuses[instanceId] = status
            val row = rows.getValue(instanceId)
            rows[instanceId] = row.copy(status = status, attempt = attempt ?: row.attempt)
        }

        // As the orchestrator's update: it keeps the row's status and attempt, and never clears a saved report.
        private fun save(update: TaskInstance) {
            val row = rows.getValue(update.instanceId)
            rows[update.instanceId] = update.copy(
                status = row.status,
                attempt = row.attempt,
                executionValidationReport = update.executionValidationReport ?: row.executionValidationReport,
            )
        }

        /** The stage a row waits for, read from the results saved on it, as the orchestrator reads it. */
        private fun TaskInstance.waitsFor() = when {
            executionValidationReport == null -> ValidationStage.EXECUTION_VALIDATION
            dockerFileContent == null -> ValidationStage.DOCKERFILE_VALIDATION
            else -> ValidationStage.IMAGE_BAKE
        }
    }

    private object AcceptingAgent : ExecutionValidationAgent {
        override suspend fun execute(
            container: DockerContainer,
            taskBuilder: SWETaskBuilder,
            setupCommands: Map<String, List<String>>?,
        ) = ExecutionValidationAgentResult.Accepted(
            failToPass = listOf(TestSuite("CalculatorTest", "mvn test -Dtest=CalculatorTest")),
            passToPass = emptyList(),
            setupCommands = mapOf("" to listOf("mvn install")),
        )
    }

    private class CountingAgent : ExecutionValidationAgent by AcceptingAgent {
        var calls = 0

        override suspend fun execute(
            container: DockerContainer,
            taskBuilder: SWETaskBuilder,
            setupCommands: Map<String, List<String>>?,
        ): ExecutionValidationAgentResult {
            calls++
            return AcceptingAgent.execute(container, taskBuilder, setupCommands)
        }
    }

    /** Memory whose first store fails, as the orchestrator's can, after the dataset write. */
    private class FailingOnceMemory(
        private val delegate: InMemoryValidationMemory = InMemoryValidationMemory(),
    ) : ExecutionValidationMemoryStorage by delegate {
        private var failed = false

        override suspend fun saveStatus(status: ExecutionValidationMemoryStatus) {
            if (!failed && status is ExecutionValidationMemoryStatus.Accepted) {
                failed = true
                throw IOException("Memory store timed out")
            }
            delegate.saveStatus(status)
        }
    }

    private companion object {
        const val BATCH = "batch"
        const val RUN = "run"
        const val COLLECTION = "collection"

        fun id(changeId: String) = "owner_repo-$changeId"

        fun taskBuilder(changeId: String) = SWETaskBuilder(owner = "owner", repoName = "repo", changeId = changeId).apply {
            problemContext = SWETask.ProblemContext(problemStatement = "problem", hintsText = null)
            repository.commit = "abc"
            repository.httpUrl = "https://github.com/owner/repo.git"
            codeChange.codePatch = "code patch"
            codeChange.testPatch = "test patch"
            codeChange.createdAt = Instant.fromEpochSeconds(0)
            codeChange.resolvingIssueIds = emptyList()
            codeChange.isCommit = false
        }
    }
}
