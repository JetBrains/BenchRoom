package org.jetbrains.research.benchmark.assistant.execution

import org.jetbrains.research.benchmark.assistant.execution.storage.LocalValidationStorage
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgent
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgentResult
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationMemoryStorage
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.InMemoryValidationMemory
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.config.LocalConfigLoader
import org.jetbrains.research.benchmark.assistant.config.ValidationStageConfig
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.content.BakeResult
import org.jetbrains.research.benchmark.assistant.docker.content.DockerContentManager
import org.jetbrains.research.benchmark.assistant.docker.content.ImageBaker
import org.jetbrains.research.benchmark.assistant.docker.content.ValidDockerfile
import org.jetbrains.research.benchmark.assistant.docker.content.ValidatedDockerfile
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.search.stage.storage.InMemorySearchStageStorage
import org.jetbrains.research.benchmark.assistant.statistics.NoopExecutionStatsCollector
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import java.nio.file.Path
import java.util.Collections
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

/** The order in which the production launcher runs the stages' containers, logged as "EV0" for execution validation, "DV0" for Dockerfile validation, "IB0" for the image bake, and so on. */
class ValidationStagesOrderTest {

    private val storage = InMemorySearchStageStorage()
    private val validation = LocalValidationStorage(storage)
    private val started: MutableList<String> = Collections.synchronizedList(mutableListOf())

    @Test
    fun `each task goes through every stage before the next one starts`() = runTest {
        queueTasks("0", "1", "2")

        runStages()

        assertEquals(listOf("EV0", "DV0", "IB0", "EV1", "DV1", "IB1", "EV2", "DV2", "IB2"), started)
        assertEquals(3, storage.readSavedTasks().size)
    }

    // In real time: under runTest, work another thread holds would not count as pending, so an overlap could go unseen.
    @Test
    fun `execution validation doesn't start the next task while a Dockerfile is still being validated`() = runBlocking {
        queueTasks("0", "1")
        val dockerfileValidationStarted = CompletableDeferred<Unit>()
        val releaseDockerfileValidation = CompletableDeferred<Unit>()
        val heldDockerfileValidation = object : DockerContentManager {
            override suspend fun validate(task: SWETaskBuilder, report: ExecutionValidationRuntimeReport, containerService: DockerContainerService): ValidatedDockerfile {
                started += "DV${task.changeId}"
                dockerfileValidationStarted.complete(Unit)
                releaseDockerfileValidation.await()
                return ValidDockerfile("dockerfile")
            }
        }

        val run = launch(Dispatchers.Default) { runStages(dockerContentManager = heldDockerfileValidation) }
        withTimeout(5.seconds) { dockerfileValidationStarted.await() }
        // Long enough for execution validation to claim and start task 1 if it could run beside Dockerfile validation.
        delay(500)
        assertEquals(listOf("EV0", "DV0"), started.toList())

        releaseDockerfileValidation.complete(Unit)
        withTimeout(5.seconds) { run.join() }
        assertEquals(listOf("EV0", "DV0", "IB0", "EV1", "DV1", "IB1"), started.toList())
        assertEquals(2, storage.readSavedTasks().size)
    }

    @Test
    fun `an empty input ends the run without starting a container`() = runTest {
        runStages()

        assertEquals(emptyList(), started)
    }

    @Test
    fun `a restart finishes the tasks queued for the later stages before execution validation starts a new one`() = runTest {
        // As if a run stopped with task 0 waiting for its image bake and task 1 waiting for Dockerfile validation.
        queueTasks("0")
        runExecutionValidationStep()
        dockerfileValidationStep(
            storage = validation,
            onValidationComplete = {},
            statsCollector = NoopExecutionStatsCollector,
            newDockerContentManager = { LoggingDockerContentManager(started) },
            newContainerService = { mockk(relaxed = true) },
        )
        queueTasks("1")
        runExecutionValidationStep()
        queueTasks("2")
        started.clear()

        runStages()

        assertEquals(listOf("IB0", "DV1", "IB1", "EV2", "DV2", "IB2"), started)
    }

    @Test
    fun `tasks already queued for Dockerfile validation finish after the task limit is reached`() = runTest {
        queueTasks("0", "1")
        repeat(2) { runExecutionValidationStep() }
        queueTasks("2", "3")
        started.clear()

        runStages(maxTasksToValidate = 1)

        assertEquals(listOf("DV0", "IB0", "DV1", "IB1", "EV2", "DV2", "IB2"), started)
        assertEquals(3, storage.readSavedTasks().size)
    }

    @Test
    fun `cache housekeeping runs before the first task and after each task, not while the queue stays empty`() = runTest {
        queueTasks("0", "1")
        var polls = 0

        // The search goes on for a while after the queue is empty: the loop idles without measuring the disk again
        runStages(searchProcessIsFinished = { ++polls > 5 }, beforeNextTask = { started += "HK" })

        assertEquals(listOf("HK", "EV0", "DV0", "IB0", "HK", "EV1", "DV1", "IB1", "HK"), started)
    }

    @Test
    fun `cache housekeeping doesn't run again after a task whose verdict is remembered`() = runTest {
        queueTasks("0", "1")
        val memory = InMemoryValidationMemory().apply {
            saveStatus(
                ExecutionValidationMemoryStatus.Accepted(
                    taskInstanceId = "owner_repo-0",
                    validationStrategy = ValidationStrategy.SWE_BENCH,
                    tests = SWETask.Tests(failToPass = listOf(TestSuite("CalculatorTest", "mvn test")), passToPass = emptyList()),
                    environment = Environment(dockerFileContent = "accepted before", imageUrl = null),
                )
            )
        }

        runStages(memory = memory, beforeNextTask = { started += "HK" })

        // Task 0 starts no container, so the disk is measured once before task 1, not twice
        assertEquals(listOf("HK", "EV1", "DV1", "IB1", "HK"), started)
    }

    @Test
    fun `after a restart cache housekeeping runs before the resumed Dockerfile validation`() = runTest {
        queueTaskForDockerfileValidation("0")
        queueTasks("1")

        runStages(beforeNextTask = { started += "HK" })

        assertEquals(listOf("HK", "DV0", "IB0", "HK", "EV1", "DV1", "IB1", "HK"), started)
    }

    @Test
    fun `after a restart cache housekeeping that cannot keep the disk within its limits starts no container`() = runTest {
        queueTaskForDockerfileValidation("0")

        val e = runCatching {
            runStages(beforeNextTask = { throw IllegalStateException("Cache housekeeping: disk full, the run stops") })
        }.exceptionOrNull()

        assertEquals("Cache housekeeping: disk full, the run stops", e?.message)
        assertEquals(emptyList(), started)
        // Task 0 is still queued for Dockerfile validation
        assertEquals("0", storage.readNewItemToProcess(StageDataSlot.EXECUTION_VALIDATED, ExecutionValidatedTask.serializer())?.value?.task?.changeId)
    }

    @Test
    fun `cache housekeeping that cannot keep the disk within its limits stops the run before the next claim`() = runTest {
        queueTasks("0", "1")
        var checks = 0

        val e = runCatching {
            runStages(beforeNextTask = { if (++checks == 2) throw IllegalStateException("Cache housekeeping: disk full, the run stops") })
        }.exceptionOrNull()

        assertEquals("Cache housekeeping: disk full, the run stops", e?.message)
        assertEquals(listOf("EV0", "DV0", "IB0"), started)
        assertEquals(1, storage.readSavedTasks().size)
        // Task 1 was never claimed: another agent can still validate it
        assertEquals("1", storage.readNewItemToProcess(StageDataSlot.TASK_INSTANCES, SWETaskBuilder.serializer())?.value?.changeId)
    }

    @Test
    fun `cache housekeeping runs after each bake of tasks queued only for the bake`() = runTest {
        queueTasksForBake("0", "1")

        runStages(beforeNextTask = { started += "HK" })

        assertEquals(listOf("HK", "IB0", "HK", "IB1", "HK"), started)
    }

    @Test
    fun `cache housekeeping that cannot keep the disk within its limits stops the run before the next bake`() = runTest {
        queueTasksForBake("0", "1")
        var checks = 0

        val e = runCatching {
            runStages(beforeNextTask = { if (++checks == 2) throw IllegalStateException("Cache housekeeping: disk full, the run stops") })
        }.exceptionOrNull()

        assertEquals("Cache housekeeping: disk full, the run stops", e?.message)
        assertEquals(listOf("IB0"), started)
        assertEquals("1", storage.readNewItemToProcess(StageDataSlot.DOCKERFILE_VALIDATED, DockerfileValidatedTask.serializer())?.value?.task?.codeChange?.changeId)
    }

    @Test
    fun `after a restart cache housekeeping runs between the resumed bake and the next task`() = runTest {
        queueTasksForBake("0")
        queueTasks("1")

        runStages(beforeNextTask = { started += "HK" })

        assertEquals(listOf("HK", "IB0", "HK", "EV1", "DV1", "IB1", "HK"), started)
    }

    // As a bake-only run queues an existing dataset, or as a run that stopped before baking them leaves them
    private suspend fun queueTasksForBake(vararg changeIds: String) = storage.saveNewItems(
        StageDataSlot.DOCKERFILE_VALIDATED,
        changeIds.map { changeId ->
            val task = taskBuilder(changeId).apply {
                tests = SWETask.Tests(failToPass = listOf(TestSuite("CalculatorTest", "mvn test -Dtest=CalculatorTest")), passToPass = emptyList())
                repository.url = repository.httpUrl
                repository.environment = Environment(dockerFileContent = "FROM base")
            }.build()
            SearchItem(DockerfileValidatedTask(task, isDockerInDocker = false))
        },
        DockerfileValidatedTask.serializer(),
    )

    // The agent has accepted the task, as if a run stopped just after queueing it for Dockerfile validation
    private suspend fun queueTaskForDockerfileValidation(changeId: String) {
        queueTasks(changeId)
        executionValidationStep(
            storage = validation,
            memory = InMemoryValidationMemory(),
            executionValidationConfig = mockedExecutionValidationConfig(),
            onValidationComplete = {},
            statsCollector = NoopExecutionStatsCollector,
            newExecutionValidator = ::executionValidator,
        )
        started.clear()
    }

    private suspend fun queueTasks(vararg changeIds: String) =
        storage.saveNewItems(StageDataSlot.TASK_INSTANCES, changeIds.map { SearchItem(taskBuilder(it)) }, SWETaskBuilder.serializer())

    private suspend fun runExecutionValidationStep() = executionValidationStep(
        storage = validation,
        memory = InMemoryValidationMemory(),
        executionValidationConfig = mockedExecutionValidationConfig(),
        onValidationComplete = {},
        statsCollector = NoopExecutionStatsCollector,
        newExecutionValidator = ::executionValidator,
    )

    private suspend fun runStages(
        maxTasksToValidate: Int = Int.MAX_VALUE,
        dockerContentManager: DockerContentManager = LoggingDockerContentManager(started),
        searchProcessIsFinished: () -> Boolean = { true },
        memory: ExecutionValidationMemoryStorage = InMemoryValidationMemory(),
        beforeNextTask: suspend () -> Unit = {},
    ) = runValidationStages(
        validationStageConfig = validationStageConfig(maxTasksToValidate),
        storage = validation,
        memoryStorage = memory,
        searchProcessIsFinished = searchProcessIsFinished,
        onValidationComplete = {},
        statsCollector = NoopExecutionStatsCollector,
        newExecutionValidator = ::executionValidator,
        newDockerContentManager = { dockerContentManager },
        newImageBaker = { LoggingImageBaker(started) },
        newContainerService = { mockk(relaxed = true) },
        beforeNextTask = beforeNextTask,
    )

    // Clones as the validator below does: a task completed from memory gets the run's clone URL
    private suspend fun validationStageConfig(maxTasksToValidate: Int): ValidationStageConfig {
        val default = LocalConfigLoader(Path.of("src/main/resources/config/default")).loadValidation()
        return default.copy(
            params = default.params.copy(maxTasksToValidate = maxTasksToValidate),
            executionValidation = default.executionValidation.copy(cloneMethod = mockedExecutionValidationConfig().cloneMethod),
        )
    }

    private fun executionValidator() = ExecutionValidator(
        dockerConfig = mockedContainerDockerConfig,
        containerService = mockk<DockerContainerService>(relaxed = true),
        executionValidationAgent = LoggingAgent(started),
        executionValidationConfig = mockedExecutionValidationConfig(),
        memory = InMemoryValidationMemory(),
    )

    private class LoggingAgent(private val started: MutableList<String>) : ExecutionValidationAgent {
        override suspend fun execute(
            container: DockerContainer,
            taskBuilder: SWETaskBuilder,
            setupCommands: Map<String, List<String>>?,
        ): ExecutionValidationAgentResult {
            started += "EV${taskBuilder.changeId}"
            return ExecutionValidationAgentResult.Accepted(
                failToPass = listOf(TestSuite("CalculatorTest", "mvn test -Dtest=CalculatorTest")),
                passToPass = emptyList(),
                setupCommands = emptyMap(),
            )
        }
    }

    private class LoggingDockerContentManager(private val started: MutableList<String>) : DockerContentManager {
        override suspend fun validate(task: SWETaskBuilder, report: ExecutionValidationRuntimeReport, containerService: DockerContainerService): ValidatedDockerfile {
            started += "DV${task.changeId}"
            return ValidDockerfile("dockerfile")
        }
    }

    private class LoggingImageBaker(private val started: MutableList<String>) : ImageBaker {
        override suspend fun bake(validated: DockerfileValidatedTask, containerService: DockerContainerService): BakeResult {
            started += "IB${validated.task.codeChange.changeId}"
            return BakeResult.Baked(imageUrl = null)
        }
    }

    private companion object {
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
