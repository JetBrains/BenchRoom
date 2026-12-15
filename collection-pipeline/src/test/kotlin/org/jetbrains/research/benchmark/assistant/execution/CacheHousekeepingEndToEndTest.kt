package org.jetbrains.research.benchmark.assistant.execution

import org.jetbrains.research.benchmark.assistant.execution.storage.LocalValidationStorage
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.streaming.StreamFrame
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.agent.micro.docker.DockerContentRepairer
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgent
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgentResult
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.InMemoryValidationMemory
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CacheHousekeepingConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CacheTargetConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerImageConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MountConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MountType
import org.jetbrains.research.benchmark.assistant.config.LocalConfigLoader
import org.jetbrains.research.benchmark.assistant.config.ValidationStageConfig
import org.jetbrains.research.benchmark.assistant.dataset.AtomicJsonDatasetWriter
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.DockerImage
import org.jetbrains.research.benchmark.assistant.docker.content.ContainerValidator
import org.jetbrains.research.benchmark.assistant.docker.content.DockerContentManagerImpl
import org.jetbrains.research.benchmark.assistant.docker.content.ImageBakerImpl
import org.jetbrains.research.benchmark.assistant.docker.imagesave.NoOpImageSaver
import org.jetbrains.research.benchmark.assistant.housekeeping.CacheHousekeepingExhaustedException
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.search.stage.storage.FileSystemSearchStageStorage
import org.jetbrains.research.benchmark.assistant.statistics.NoopExecutionStatsCollector
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.testutils.calculatorPullRequest
import org.jetbrains.research.benchmark.assistant.testutils.calculatorRepository
import org.jetbrains.research.benchmark.assistant.testutils.getResourcePath
import org.jetbrains.research.benchmark.assistant.util.testoutput.HeuristicTestOutputClassifier
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Cache housekeeping as the pipeline runs it, through [executionProcess] with its config: real Docker, a cache volume
 * mounted in the task containers, the real cleanup script, real Dockerfile validation and file-backed storage. Only the
 * LLM is replaced: the agent is scripted, and the Dockerfile repairer must not be needed.
 */
@Tag("docker")
class CacheHousekeepingEndToEndTest {

    @TempDir
    lateinit var dir: Path

    private val volume = "benchroom-housekeeping-e2e-${UUID.randomUUID().toString().take(8)}"
    private val containerService = DockerContainerService()
    private val storage by lazy {
        FileSystemSearchStageStorage(
            datasetPath = dir.resolve("dataset.json"),
            slotPaths = StageDataSlot.entries.associateWith { dir.resolve("${it.name.lowercase()}.json") },
            datasetWriter = AtomicJsonDatasetWriter,
        )
    }
    private val validation by lazy { LocalValidationStorage(storage) }

    /** Per task, what it found in the cache when its container started, and what is in the cache once the run is over. */
    private val foundAtStart = mutableMapOf<String, Set<String>>()

    @AfterEach
    fun cleanUp() = runBlocking {
        containerService.removeOwnContainers()
        docker("volume", "rm", "-f", volume)
        Unit
    }

    @Test
    fun `the cache is cleaned before each task starts, an excluded directory stays, and both tasks reach the dataset`() = runBlocking {
        // 3 MiB of an earlier run and 1 MiB in the excluded directory, the limit is 1 MiB
        fillCache("head -c 3145728 /dev/zero > /v/scratch/earlier-run")
        queueTasks("1", "2")

        runPipeline(reserveGb = 0.0)

        // The first task found the cache already cleaned; the 3 MiB the first task wrote were gone before the second
        assertEquals(mapOf("1" to setOf("keep"), "2" to setOf("keep")), foundAtStart)
        assertEquals(listOf(TaskStatus.SUCCESS, TaskStatus.SUCCESS), taskInstances().map { it.status })
        assertEquals(setOf("calculator_calculator-1", "calculator_calculator-2"), storage.readSavedTasks().map { it.instanceId }.toSet())
        // And again after the second task, before a third would be claimed
        assertEquals(setOf("keep", "keep/warm"), cacheContents())
    }

    @Test
    fun `a reserve the disk cannot have stops the run before the first claim, after cleaning every target`() = runBlocking {
        fillCache("head -c 3145728 /dev/zero > /v/scratch/earlier-run")
        queueTasks("1", "2")

        assertFailsWith<CacheHousekeepingExhaustedException> { runPipeline(reserveGb = 1_000_000.0) }

        assertEquals(emptyMap(), foundAtStart, "no task container started")
        assertEquals(listOf(TaskStatus.PENDING, TaskStatus.PENDING), taskInstances().map { it.status }, "another agent can still claim both")
        assertEquals(setOf("keep", "keep/warm"), cacheContents())
    }

    /**
     * The control for the two tests above: with housekeeping off, [executionProcess]'s hook does nothing, the same as if
     * it were removed. One task is enough: it finds the cache as the earlier run left it, and the reserve stops nothing.
     * Had the tests above passed without the hook, their observations could not tell; this one shows that they do.
     */
    @Test
    fun `without housekeeping a task finds the cache as the earlier run left it, and a reserve does not stop the run`() = runBlocking {
        fillCache("head -c 3145728 /dev/zero > /v/scratch/earlier-run")
        queueTasks("1")

        runPipeline(reserveGb = 1_000_000.0, enabled = false)

        assertEquals(mapOf("1" to setOf("earlier-run", "keep")), foundAtStart)
        assertEquals(listOf(TaskStatus.SUCCESS), taskInstances().map { it.status })
        assertEquals(setOf("earlier-run", "keep", "keep/warm", "task-1"), cacheContents())
    }

    private suspend fun runPipeline(reserveGb: Double, enabled: Boolean = true) {
        val docker = dockerConfig()
        executionProcess(
            validationStageConfig = validationStageConfig(reserveGb, docker, enabled),
            storage = validation,
            memoryStorage = InMemoryValidationMemory(),
            searchProcessIsFinished = { true },
            onValidationComplete = {},
            statsCollector = NoopExecutionStatsCollector,
            newExecutionValidator = {
                ExecutionValidator(
                    dockerConfig = docker,
                    containerService = containerService,
                    executionValidationAgent = CacheUsingAgent(),
                    executionValidationConfig = mockedExecutionValidationConfig(),
                    memory = InMemoryValidationMemory(),
                )
            },
            newDockerContentManager = {
                DockerContentManagerImpl(
                    validator = ContainerValidator(HeuristicTestOutputClassifier()),
                    repairer = DockerContentRepairer(handler = {}, executor = NoLLM, maxRepairAttempts = 1),
                )
            },
            newImageBaker = { ImageBakerImpl(NoOpImageSaver) },
        )
    }

    private suspend fun validationStageConfig(reserveGb: Double, docker: DockerConfig, enabled: Boolean): ValidationStageConfig {
        val default = LocalConfigLoader(Path.of("src/main/resources/config/default")).loadValidation()
        val housekeeping = CacheHousekeepingConfig(
            enabled = enabled,
            reserveGb = reserveGb,
            targets = listOf(
                CacheTargetConfig(
                    name = "scratch",
                    volume = volume,
                    subdir = "scratch",
                    exclude = listOf("keep"),
                    maxGb = 1.0 / 1024,
                    cleanup = getResourcePath("housekeeping/calculator-cleanup.sh").toString(),
                ),
            ),
        )
        return default.copy(
            params = default.params.copy(maxTasksToValidate = Int.MAX_VALUE),
            executionValidation = default.executionValidation.copy(cacheHousekeeping = housekeeping),
            docker = docker,
        )
    }

    /**
     * The calculator image is built here from `dockerfiles/calculator` of the test resources (tagged `calculator-test`,
     * i.e. `:latest`; nothing is pulled but its `debian:bookworm-slim` base and Maven's dependencies), then referred to by
     * tag: its own Dockerfile copies a zip that the build context of Dockerfile validation lacks. The cache volume is
     * mounted at /cache in every task container.
     */
    private suspend fun dockerConfig(): DockerConfig {
        DockerImage.fromDockerfile(tag = CALCULATOR_IMAGE, dockerfilePath = getResourcePath("dockerfiles/calculator")).build()
        val byTag = dir.resolve("calculator-by-tag").also { Files.createDirectories(it) }
        byTag.resolve("Dockerfile").writeText("FROM $CALCULATOR_IMAGE:latest\n")
        return DockerConfig(
            image = DockerImageConfig(dockerfileDirectory = byTag.toString(), dockerImageTag = "calculator-by-tag", agentExplanation = null, buildPlatform = null),
            mounts = listOf(MountConfig(machinePath = volume, containerPath = "/cache", createIfNotExists = false, type = MountType.VOLUME)),
            postCloneScript = null,
            isDockerInDocker = false,
        )
    }

    /** Records what the cache holds when the task starts, then fills it beyond its limit, as a build would. */
    private inner class CacheUsingAgent : ExecutionValidationAgent {
        override suspend fun execute(
            container: DockerContainer,
            taskBuilder: SWETaskBuilder,
            setupCommands: Map<String, List<String>>?,
        ): ExecutionValidationAgentResult {
            foundAtStart[taskBuilder.changeId] = container.runWithoutRecord("ls -A /cache/scratch").output.lines().filter { it.isNotBlank() }.toSet()
            // Not recorded: the generated Dockerfile must not write to a cache that Dockerfile validation does not mount
            container.runWithoutRecord("head -c 3145728 /dev/zero > /cache/scratch/task-${taskBuilder.changeId}")
            // Dockerfile validation replays the patch applications recorded here
            container.applyPatch(taskBuilder.codeChange.testPatch!!, isTest = true)
            container.applyPatch(taskBuilder.codeChange.codePatch!!, isTest = false)
            val changedFiles = container.getUncommittedChanges().lines().map { it.trim().substringAfter(" ") }.filter { it.isNotBlank() }.toSet()
            container.revertFilesToHead(changedFiles)
            container.run("mvn compile")
            return ExecutionValidationAgentResult.Accepted(
                failToPass = listOf(TestSuite("ProductTest", "mvn test -Dtest=ProductTest", testCompilationCommand = "mvn test-compile")),
                passToPass = listOf(TestSuite("SumTest", "mvn test -Dtest=SumTest", testCompilationCommand = "mvn test-compile")),
                setupCommands = mapOf("" to listOf("mvn compile")),
            )
        }
    }

    /** A Dockerfile that validates on the first attempt needs no repair, so the LLM is never asked. */
    private object NoLLM : PromptExecutor() {
        override suspend fun execute(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): List<Message.Response> =
            error("The Dockerfile repairer was called")

        override fun executeStreaming(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): Flow<StreamFrame> =
            throw UnsupportedOperationException()

        override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult = throw UnsupportedOperationException()

        override fun close() = Unit
    }

    private fun fillCache(command: String) {
        val result = docker(
            "run", "--rm", "-v", "$volume:/v", HELPER_IMAGE, "sh", "-c",
            "set -e; mkdir -p /v/scratch/keep; head -c 1048576 /dev/zero > /v/scratch/keep/warm; $command",
        )
        check(result.first == 0) { result.second }
    }

    private fun cacheContents(): Set<String> =
        docker("run", "--rm", "-v", "$volume:/v", HELPER_IMAGE, "sh", "-c", "cd /v/scratch && find . -mindepth 1 | sed 's|^./||'")
            .second.lines().filter { it.isNotBlank() }.toSet()

    private suspend fun queueTasks(vararg changeIds: String) =
        storage.saveNewItems(StageDataSlot.TASK_INSTANCES, changeIds.map { SearchItem(calculatorTask(it)) }, SWETaskBuilder.serializer())

    private suspend fun taskInstances() =
        storage.readAllItemsInSlot(StageDataSlot.TASK_INSTANCES, SWETaskBuilder.serializer()).sortedBy { it.value.changeId }

    private fun calculatorTask(changeId: String): SWETaskBuilder {
        val pullRequest = calculatorPullRequest()
        return SWETaskBuilder(owner = "calculator", repoName = "calculator", changeId = changeId).apply {
            problemContext = SWETask.ProblemContext(problemStatement = "Make sure that the product of a null array is 1", hintsText = null)
            repository.commit = calculatorRepository().commit
            repository.httpUrl = "/root/calculator"
            codeChange.codePatch = pullRequest.codePatch
            codeChange.testPatch = pullRequest.testPatch
            codeChange.createdAt = Instant.fromEpochSeconds(0)
            codeChange.resolvingIssueIds = emptyList()
            codeChange.isCommit = false
        }
    }

    private fun docker(vararg args: String): Pair<Int, String> {
        val process = ProcessBuilder(listOf("docker") + args).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        return process.waitFor() to output
    }

    private companion object {
        const val CALCULATOR_IMAGE = "calculator-test"
        const val HELPER_IMAGE = "ubuntu:24.04"
    }
}
