package org.jetbrains.research.benchmark.assistant.execution

import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import org.jetbrains.research.benchmark.assistant.execution.storage.acceptance
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeout
import org.jetbrains.research.benchmark.assistant.statistics.ExecutionStatsCollector
import io.mockk.mockk
import kotlinx.serialization.KSerializer
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgent
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationMemoryStorage
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgentResult
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.InMemoryValidationMemory
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.RejectionReason
import org.jetbrains.research.benchmark.assistant.common.model.domain.Collection
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.config.LocalConfigLoader
import org.jetbrains.research.benchmark.assistant.config.ValidationStageConfig
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.content.BakeResult
import org.jetbrains.research.benchmark.assistant.docker.content.DockerContentManager
import org.jetbrains.research.benchmark.assistant.docker.content.ImageBaker
import org.jetbrains.research.benchmark.assistant.docker.content.ValidatedDockerfile
import org.jetbrains.research.benchmark.assistant.orchestrator.client.PipelineRunSummary
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.search.stage.storage.FileSystemSearchStageStorage
import org.jetbrains.research.benchmark.assistant.execution.storage.LocalValidationStorage
import org.jetbrains.research.benchmark.assistant.execution.storage.ValidationStorage
import org.jetbrains.research.benchmark.assistant.statistics.InMemoryExecutionStatsCollector
import org.jetbrains.research.benchmark.assistant.tasks.DatasetWriter
import org.jetbrains.research.benchmark.assistant.dataset.AtomicJsonDatasetWriter
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import kotlin.time.Instant
import kotlin.test.assertEquals

/**
 * Shared setup for the stage step tests: local file slots, memory, stats, the fakes for the LLM and Docker, and
 * helpers that run each stage until its queue is empty.
 */
abstract class StageStepsTestBase {
    @TempDir
    lateinit var tempDir: Path

    protected val datasetWriter = FlakyDatasetWriter()
    protected val storage by lazy {
        FileSystemSearchStageStorage(
            datasetPath = tempDir.resolve("dataset.json"),
            slotPaths = StageDataSlot.entries.associateWith { tempDir.resolve("${it.name.lowercase()}.json") },
            datasetWriter = datasetWriter,
        )
    }
    /** The run's validation storage, over [storage]. */
    protected val validation by lazy { LocalValidationStorage(storage) }
    protected val memory = FlakyMemory()
    protected val stats = InMemoryExecutionStatsCollector()
    protected val completed = mutableListOf<TaskExecutionValidationResult>()

    protected fun assertCountedOnceInStats(accepted: Boolean) {
        val snapshot = stats.snapshot()
        assertEquals(1, snapshot.attempted)
        assertEquals(if (accepted) 1 else 0, snapshot.accepted)
    }

    protected suspend fun queueTask(changeId: String = CHANGE_ID) {
        storage.saveNewItems(
            StageDataSlot.TASK_INSTANCES,
            listOf(SearchItem(taskBuilder(changeId))),
            SWETaskBuilder.serializer(),
        )
    }

    protected suspend fun runAllStages(
        dockerContentManager: DockerContentManager,
        imageBaker: ImageBaker,
        reuseAcceptedTasks: Boolean = true,
    ) {
        runExecutionValidation(reuseAcceptedTasks = reuseAcceptedTasks)
        runDockerfileValidation(dockerContentManager)
        runImageBake(imageBaker)
    }

    /** Runs execution validation until its queue is empty. */
    protected suspend fun runExecutionValidation(
        agent: ExecutionValidationAgent = FakeAgent(),
        validationStorage: ValidationStorage = validation,
        statsCollector: ExecutionStatsCollector = stats,
        timeSource: TimeSource = TimeSource.Monotonic,
        validationStrategy: ValidationStrategy = ValidationStrategy.SWE_BENCH,
        reuseAcceptedTasks: Boolean = true,
    ) {
        while (
            executionValidationStep(
                storage = validationStorage,
                memory = memory,
                executionValidationConfig = mockedExecutionValidationConfig(validationStrategy),
                reuseAcceptedTasks = reuseAcceptedTasks,
                onValidationComplete = { completed += it },
                statsCollector = statsCollector,
                newExecutionValidator = { executionValidator(agent, validationStrategy) },
                timeSource = timeSource,
            ) != ExecutionStep.NO_TASK
        ) {}
    }

    protected fun executionValidator(
        agent: ExecutionValidationAgent,
        validationStrategy: ValidationStrategy = ValidationStrategy.SWE_BENCH,
    ) = ExecutionValidator(
        dockerConfig = mockedContainerDockerConfig,
        containerService = mockk<DockerContainerService>(relaxed = true),
        executionValidationAgent = agent,
        executionValidationConfig = mockedExecutionValidationConfig(validationStrategy),
        memory = memory,
    )

    /** Runs Dockerfile validation until its queue is empty. */
    protected suspend fun runDockerfileValidation(
        dockerContentManager: DockerContentManager,
        onValidationComplete: suspend (TaskExecutionValidationResult) -> Unit = { completed += it },
        validationStorage: ValidationStorage = validation,
        timeSource: TimeSource = TimeSource.Monotonic,
    ) {
        while (
            dockerfileValidationStep(
                storage = validationStorage,
                onValidationComplete = onValidationComplete,
                statsCollector = stats,
                newDockerContentManager = { dockerContentManager },
                newContainerService = { mockk(relaxed = true) },
                timeSource = timeSource,
            )
        ) {}
    }

    /** Runs the image bake until its queue is empty. */
    protected suspend fun runImageBake(
        imageBaker: ImageBaker,
        validationStorage: ValidationStorage = validation,
        onValidationComplete: suspend (TaskExecutionValidationResult) -> Unit = { completed += it },
        timeSource: TimeSource = TimeSource.Monotonic,
    ) {
        while (
            imageBakeStep(
                storage = validationStorage,
                memory = memory,
                onValidationComplete = onValidationComplete,
                statsCollector = stats,
                newImageBaker = { imageBaker },
                newContainerService = { mockk(relaxed = true) },
                timeSource = timeSource,
            )
        ) {}
    }

    protected suspend fun validationStageConfig(bakeInputDatasetPath: String, isDockerInDocker: Boolean): ValidationStageConfig {
        val default = LocalConfigLoader(Path.of("src/main/resources/config/default")).loadValidation()
        return default.copy(
            params = default.params.copy(bakeInputDatasetPath = bakeInputDatasetPath),
            docker = default.docker.copy(isDockerInDocker = isDockerInDocker),
        )
    }

    /** The validation storage, except that moving a task on to the stage reading [failingSlot] fails as an unreachable orchestrator would. */
    protected fun failingToQueue(failingSlot: StageDataSlot): ValidationStorage = object : ValidationStorage by validation {
        override suspend fun moveToDockerfileValidation(validated: ExecutionValidatedTask) {
            if (failingSlot == StageDataSlot.EXECUTION_VALIDATED) throw IOException("orchestrator unreachable")
            validation.moveToDockerfileValidation(validated)
        }

        override suspend fun moveToImageBake(validated: DockerfileValidatedTask) {
            if (failingSlot == StageDataSlot.DOCKERFILE_VALIDATED) throw IOException("orchestrator unreachable")
            validation.moveToImageBake(validated)
        }
    }

    protected suspend fun taskInstances() = storage.readAllItemsInSlot(StageDataSlot.TASK_INSTANCES, SWETaskBuilder.serializer())

    protected suspend fun executionValidated() =
        storage.readAllItemsInSlot(StageDataSlot.EXECUTION_VALIDATED, ExecutionValidatedTask.serializer())

    protected suspend fun dockerfileValidated() =
        storage.readAllItemsInSlot(StageDataSlot.DOCKERFILE_VALIDATED, DockerfileValidatedTask.serializer())

    protected class FakeAgent(
        private val error: Exception? = null,
        private val takes: Duration = Duration.ZERO,
        private val rejection: RejectionReason? = null,
    ) : ExecutionValidationAgent {
        var calls = 0

        override suspend fun execute(
            container: DockerContainer,
            taskBuilder: SWETaskBuilder,
            setupCommands: Map<String, List<String>>?,
        ): ExecutionValidationAgentResult {
            calls++
            delay(takes)
            if (error != null) throw error
            if (rejection != null) return ExecutionValidationAgentResult.Rejected(rejection)
            return ExecutionValidationAgentResult.Accepted(
                failToPass = FAIL_TO_PASS,
                passToPass = emptyList(),
                setupCommands = mapOf("" to listOf("mvn install")),
            )
        }
    }

    protected class FakeDockerContentManager(
        private val result: ValidatedDockerfile,
        private var failuresBeforeResult: Int = 0,
        private val takes: Duration = Duration.ZERO,
    ) : DockerContentManager {
        override suspend fun validate(task: SWETaskBuilder, report: ExecutionValidationRuntimeReport, containerService: DockerContainerService): ValidatedDockerfile {
            delay(takes)
            if (failuresBeforeResult-- > 0) throw IllegalStateException("Docker daemon is gone")
            return result
        }
    }

    protected class FakeImageBaker(
        private val result: BakeResult,
        private var failuresBeforeResult: Int = 0,
        private val takes: Duration = Duration.ZERO,
    ) : ImageBaker {
        val baked = mutableListOf<DockerfileValidatedTask>()

        override suspend fun bake(validated: DockerfileValidatedTask, containerService: DockerContainerService): BakeResult {
            delay(takes)
            if (failuresBeforeResult-- > 0) throw IllegalStateException("Docker daemon is gone")
            baked += validated
            return result
        }
    }

    /** Times out the way a coroutine timeout inside a bake does, for [timingOutTask] only. */
    protected class TimingOutImageBaker(private val timingOutTask: String) : ImageBaker {
        override suspend fun bake(validated: DockerfileValidatedTask, containerService: DockerContainerService): BakeResult {
            if (validated.task.instanceId == timingOutTask) withTimeout(1.seconds) { awaitCancellation() }
            return BakeResult.Baked("registry/${validated.task.instanceId}:latest")
        }
    }

    /** Records the outcomes the stages complete task instances with. */
    protected class OutcomeRecordingStorage(private val delegate: ValidationStorage) : ValidationStorage by delegate {
        val outcomes = mutableListOf<ExecutionValidationMemoryStatus>()

        override suspend fun accept(stage: ValidationStage, task: SWETask, strategy: ValidationStrategy?) {
            strategy?.let { outcomes += acceptance(task, it) }
            delegate.accept(stage, task, strategy)
        }

        override suspend fun reject(stage: ValidationStage, task: SWETaskBuilder, rejection: ExecutionValidationMemoryStatus.Rejected) {
            outcomes += rejection
            delegate.reject(stage, task, rejection)
        }
    }

    /** Stands in for the orchestrator's memory, whose store can time out. */
    protected class FlakyMemory(
        private val delegate: InMemoryValidationMemory = InMemoryValidationMemory(),
    ) : ExecutionValidationMemoryStorage by delegate {
        var failuresBeforeSave = 0

        override suspend fun saveStatus(status: ExecutionValidationMemoryStatus) {
            if (failuresBeforeSave-- > 0) throw IOException("Memory store timed out")
            delegate.saveStatus(status)
        }
    }

    /** Fails every write of [failingTask], and the first [failuresBeforeWrite] writes of any task. */
    protected class FlakyDatasetWriter : DatasetWriter {
        var failingTask: String? = null
        var failuresBeforeWrite = 0
        val attempts = mutableListOf<String>()

        override suspend fun write(task: SWETask, datasetPath: Path) {
            attempts += task.instanceId
            check(task.instanceId != failingTask) { "Disk full" }
            if (failuresBeforeWrite-- > 0) throw IOException("Disk full")
            AtomicJsonDatasetWriter.write(task, datasetPath)
        }
    }

    protected companion object {
        const val CHANGE_ID = "42"
        const val INSTANCE_ID = "owner_repo-42"
        val FAIL_TO_PASS = listOf(TestSuite("CalculatorTest", "mvn test -Dtest=CalculatorTest"))
        val REMEMBERED_FAIL_TO_PASS = listOf(TestSuite("RememberedTest", "mvn test -Dtest=RememberedTest"))

        // A remote run's storage resolves its collection through the run, and names the batch it claims from in its writes
        const val RUN = "run"
        const val COLLECTION = "collection"
        const val CLAIMED_BATCH = "batch"
        val PIPELINE_RUN = PipelineRunSummary(RUN, Collection(COLLECTION, "tag", "owner", Instant.DISTANT_PAST, Instant.DISTANT_PAST))

        fun rememberedAcceptance(strategy: ValidationStrategy) = ExecutionValidationMemoryStatus.Accepted(
            taskInstanceId = INSTANCE_ID,
            validationStrategy = strategy,
            tests = SWETask.Tests(failToPass = REMEMBERED_FAIL_TO_PASS, passToPass = emptyList()),
            environment = Environment(dockerFileContent = "remembered dockerfile", imageUrl = "registry/remembered:latest"),
        )

        fun datasetTask(changeId: String = CHANGE_ID, dockerfile: String?) = taskBuilder(changeId).apply {
            tests = SWETask.Tests(failToPass = FAIL_TO_PASS, passToPass = emptyList())
            repository.url = repository.httpUrl
            repository.environment = dockerfile?.let { Environment(dockerFileContent = it) }
        }.build()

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
