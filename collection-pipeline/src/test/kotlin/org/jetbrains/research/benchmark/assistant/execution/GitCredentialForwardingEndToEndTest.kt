package org.jetbrains.research.benchmark.assistant.execution

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.streaming.StreamFrame
import io.mockk.coVerify
import io.mockk.spyk
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgent
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgentResult
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.InMemoryValidationMemory
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerConfig
import org.jetbrains.research.benchmark.assistant.config.LocalConfigLoader
import org.jetbrains.research.benchmark.assistant.config.ValidationStageConfig
import org.jetbrains.research.benchmark.assistant.dataset.AtomicJsonDatasetWriter
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.DockerImage
import org.jetbrains.research.benchmark.assistant.docker.content.ContainerValidator
import org.jetbrains.research.benchmark.assistant.docker.content.Credentials
import org.jetbrains.research.benchmark.assistant.docker.content.DockerContentManagerImpl
import org.jetbrains.research.benchmark.assistant.docker.content.ImageBakerImpl
import org.jetbrains.research.benchmark.assistant.docker.imagesave.LocalImageSaver
import org.jetbrains.research.benchmark.assistant.agent.micro.docker.DockerContentRepairer
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.search.stage.storage.FileSystemSearchStageStorage
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.execution.storage.LocalValidationStorage
import org.jetbrains.research.benchmark.assistant.statistics.NoopExecutionStatsCollector
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.testutils.getResourcePath
import org.jetbrains.research.benchmark.assistant.util.testoutput.HeuristicTestOutputClassifier
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.TestInstance
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Instant

/**
 * The git credential's variable names as the pipeline forwards them, through every stage with real Docker and
 * file-backed slots: execution validation records them in the checkout action, Dockerfile validation builds its image
 * with them as secrets and queues them for the bake, which builds with them again. Only the agent is scripted, and the
 * Dockerfile repairer must not be needed.
 *
 * The task's base commit is newer than the image, so the Dockerfile's build has to fetch it, and a build without the
 * secrets fails at the fetch's login (`GitTransportCheckoutTest`). The server, the project and the preset in
 * `git-transport/` are a copy of those in core's test resources (only the HTTPS preset).
 */
@Tag("docker")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GitCredentialForwardingEndToEndTest {
    private val runId = UUID.randomUUID().toString().take(8)
    private val serverName = "git-forwarding-server-$runId"
    private val repositoryImage = "git-forwarding-repository-$runId"
    private val projectImage = "git-forwarding-project-$runId"
    private val workDirectory: Path = Files.createTempDirectory("git-forwarding-")
    private val credentialEnv = mapOf(USER_ENV to "benchroom", TOKEN_ENV to TOKEN)
    // A spy, to see what each build gets: see the test.
    private val containerService = spyk(
        DockerContainerService(
            containerServiceId = "git-forwarding-test-$runId",
            hostEnvironment = credentialEnv::get,
        )
    )
    private val storage = FileSystemSearchStageStorage(
        datasetPath = workDirectory.resolve("dataset.json"),
        slotPaths = StageDataSlot.entries.associateWith { workDirectory.resolve("${it.name.lowercase()}.json") },
        datasetWriter = AtomicJsonDatasetWriter,
    )

    /** Every slot file as it was right after a stage wrote it, so that items a later stage consumed are seen too. */
    private val slotWrites = mutableListOf<Pair<StageDataSlot, String>>()
    private val agentLeaks = mutableListOf<String>()

    private lateinit var server: String
    private lateinit var newCommit: String

    private val httpsUrl get() = "https://$server:8443/git/project.git"

    @BeforeAll
    fun startServerAndBakeProjectImage(): Unit = runBlocking {
        DockerImage.fromDockerfile(tag = SERVER_IMAGE, dockerfilePath = getResourcePath("git-transport/server")).build()
        docker("run", "-d", "--name", serverName, SERVER_IMAGE)
        server = docker("inspect", "-f", "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}", serverName)
        awaitServer()

        // The image of the project at its first commit, as an image with `repository_in_image` is made.
        DockerImage.fromDockerfile(tag = CLIENT_IMAGE, dockerfilePath = getResourcePath("git-transport/client")).build()
        val seed = "git-forwarding-seed-$runId"
        docker("run", "-d", "--name", seed, CLIENT_IMAGE, "tail", "-f", "/dev/null")
        try {
            // The login as exec environment, which the committed image does not keep; origin ends up without it.
            docker(
                "exec", "-e", "U=benchroom", "-e", "T=$TOKEN", seed, "sh", "-c",
                "git clone -q https://\$U:\$T@$server:8443/git/project.git . && git remote set-url origin $httpsUrl",
            )
            docker("commit", seed, "$repositoryImage:latest")
        } finally {
            docker("rm", "-f", seed)
        }

        // An empty Gradle build in the new commit: the bake recognises the project by it and needs no warm cache for it;
        // a project it doesn't recognise is baked for every build tool, and Maven's empty repository fails that.
        docker("exec", serverName, "sh", "-c", "cd /srv/work && touch build.gradle && git add build.gradle")
        newCommit = docker("exec", serverName, "commit.sh", "/srv/repo-content/v2/README.md", "Second version")
        Files.createDirectories(workDirectory.resolve("image"))
        workDirectory.resolve("image/Dockerfile").writeText("FROM $repositoryImage:latest\nWORKDIR /project\n")
    }

    @AfterAll
    fun cleanUp(): Unit = runBlocking {
        containerService.removeOwnContainers()
        dockerOrNull("rm", "-f", serverName)
        val instanceId = task().instanceId.lowercase()
        // Dockerfile validation keeps the image it validated.
        listOf("$repositoryImage:latest", "$projectImage:latest", "$instanceId:$IMAGE_TAG", "dockerfile-validation-$instanceId:latest").forEach { dockerOrNull("rmi", "-f", it) }
        workDirectory.toFile().deleteRecursively()
    }

    @Test
    fun `the credential's names reach both image builds through the queues, and its values no saved file`(): Unit = runBlocking {
        storage.saveNewItems(StageDataSlot.TASK_INSTANCES, listOf(SearchItem(task())), SWETaskBuilder.serializer())

        runStages()

        // Dockerfile validation's build fetches the new commit, so it fails without the secrets. The bake's build of the
        // same Dockerfile reuses that cached layer (secrets are not part of the cache key), so only the arguments show
        // that the secrets reach it, as they must on a machine without that cache.
        val instanceId = task().instanceId.lowercase()
        val secrets = listOf(USER_ENV, TOKEN_ENV)
        coVerify(exactly = 1) { containerService.buildImage(any(), "dockerfile-validation-$instanceId:latest", secrets) }
        coVerify(exactly = 1) { containerService.buildImage(any(), "image_bake-$instanceId:latest", secrets) }
        assertEquals(listOf(TaskStatus.SUCCESS), storage.readAllItemsInSlot(StageDataSlot.TASK_INSTANCES, SWETaskBuilder.serializer()).map { it.status })
        val saved = storage.readSavedTasks().single()
        assertContains(saved.repository.environment?.dockerFileContent.orEmpty(), "--mount=type=secret,id=$TOKEN_ENV")
        assertEquals(listOf(""), agentLeaks, "The agent's commands see the credential")

        val queuedForBake = slotWrites.filter { (slot, _) -> slot == StageDataSlot.DOCKERFILE_VALIDATED }
            .flatMap { (_, file) -> Json.parseToJsonElement(file).jsonObject.getValue("items").jsonArray }
            .single().jsonObject.getValue("value").jsonObject.getValue("buildSecrets").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(secrets, queuedForBake)
        val files = slotWrites.map { it.second } + workDirectory.resolve("dataset.json").readText()
        assertFalse(files.any { TOKEN in it }, "A saved file holds the token")
    }

    private suspend fun runStages() {
        val docker = dockerConfig()
        val config = validationStageConfig(docker)
        runValidationStages(
            validationStageConfig = config,
            storage = LocalValidationStorage(recordingWrites(storage)),
            memoryStorage = InMemoryValidationMemory(),
            searchProcessIsFinished = { true },
            onValidationComplete = {},
            statsCollector = NoopExecutionStatsCollector,
            newExecutionValidator = {
                ExecutionValidator(
                    dockerConfig = docker,
                    containerService = containerService,
                    executionValidationAgent = PatchingAgent(),
                    executionValidationConfig = config.executionValidation,
                    memory = InMemoryValidationMemory(),
                )
            },
            newDockerContentManager = {
                DockerContentManagerImpl(
                    validator = ContainerValidator(HeuristicTestOutputClassifier()),
                    repairer = DockerContentRepairer(handler = {}, executor = NoLLM, maxRepairAttempts = 1),
                )
            },
            newImageBaker = {
                ImageBakerImpl(LocalImageSaver(tag = IMAGE_TAG), credentials = { Credentials.catalog.withValues(emptyMap()) })
            },
            newContainerService = { containerService },
        )
    }

    private suspend fun validationStageConfig(docker: DockerConfig): ValidationStageConfig {
        val default = LocalConfigLoader(Path.of("src/main/resources/config/default")).loadValidation()
        return default.copy(
            params = default.params.copy(maxTasksToValidate = 1),
            executionValidation = mockedExecutionValidationConfig(),
            docker = docker,
        )
    }

    /** The `git-transport/presets/https` preset, with this run's server and image. */
    private fun dockerConfig(): DockerConfig {
        val preset = getResourcePath("git-transport/presets/https/docker.json").readText()
            .replace("{{IMAGE_DIRECTORY}}", workDirectory.resolve("image").toString())
            .replace("{{IMAGE_TAG}}", projectImage)
            .replace("{{GIT_SERVER}}", server)
        return Json { ignoreUnknownKeys = true }.decodeFromString(DockerConfig.serializer(), preset)
    }

    private fun recordingWrites(storage: SearchStorage) = object : SearchStorage by storage {
        override suspend fun <T> saveNewItems(slot: StageDataSlot, newItems: List<SearchItem<T>>, serializer: KSerializer<T>) {
            storage.saveNewItems(slot, newItems, serializer)
            record(slot)
        }

        override suspend fun <T> replaceItems(slot: StageDataSlot, newItems: List<SearchItem<T>>, serializer: KSerializer<T>) {
            storage.replaceItems(slot, newItems, serializer)
            record(slot)
        }

        private fun record(slot: StageDataSlot) {
            slotWrites += slot to workDirectory.resolve("${slot.name.lowercase()}.json").readText()
        }
    }

    /**
     * Records the patches for Dockerfile validation to replay, as the real agent does, and the one test. Its leak probe
     * is not recorded: the probe's command holds the token, which would then be in the actions and the saved files.
     */
    private inner class PatchingAgent : ExecutionValidationAgent {
        override suspend fun execute(
            container: DockerContainer,
            taskBuilder: SWETaskBuilder,
            setupCommands: Map<String, List<String>>?,
        ): ExecutionValidationAgentResult {
            agentLeaks += container.runWithoutRecord("printenv | grep -e $TOKEN -e $TOKEN_ENV; true").output.trim()
            container.applyPatch(taskBuilder.codeChange.testPatch!!, isTest = true)
            container.applyPatch(taskBuilder.codeChange.codePatch!!, isTest = false)
            container.revertFilesToHead(setOf("feature.test", "feature.txt"))
            return ExecutionValidationAgentResult.Accepted(
                failToPass = listOf(TestSuite("feature", TEST_COMMAND)),
                passToPass = emptyList(),
                setupCommands = emptyMap(),
            )
        }
    }

    private fun task() = SWETaskBuilder(owner = "git-forwarding", repoName = "project", changeId = "1").apply {
        problemContext = SWETask.ProblemContext(problemStatement = "Add the feature", hintsText = null)
        repository.commit = if (::newCommit.isInitialized) newCommit else null
        repository.httpUrl = if (::server.isInitialized) httpsUrl else null
        codeChange.testPatch = TEST_PATCH
        codeChange.codePatch = CODE_PATCH
        codeChange.createdAt = Instant.fromEpochSeconds(0)
        codeChange.resolvingIssueIds = emptyList()
        codeChange.isCommit = false
    }

    private suspend fun awaitServer() {
        repeat(50) {
            if (dockerOrNull("exec", serverName, "sh", "-c", "pidof sshd && pidof lighttpd") != null) return
            delay(200)
        }
        error("The git server did not start: ${dockerOrNull("logs", serverName)}")
    }

    private fun docker(vararg args: String): String =
        checkNotNull(dockerOrNull(*args)) { "docker ${args.joinToString(" ")} failed" }

    private fun dockerOrNull(vararg args: String): String? {
        val process = ProcessBuilder(listOf("docker") + args).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        return if (process.waitFor() == 0) output.trim() else null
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

    private companion object {
        const val SERVER_IMAGE = "git-transport-server-test"
        const val CLIENT_IMAGE = "git-transport-client-test"
        const val IMAGE_TAG = "git-forwarding-test"
        const val USER_ENV = "BENCHROOM_TEST_GIT_USER"
        const val TOKEN_ENV = "BENCHROOM_TEST_GIT_TOKEN"

        /** The server's login (`git-transport/server/Dockerfile`); a fake, only valid for the test server. */
        const val TOKEN = "test-token-not-a-secret"

        /**
         * Prints what the heuristic classifier reads (a pytest summary), which decides alone in Dockerfile
         * validation. Not TeamCity test messages: TeamCity reads them from this test's log and reports a failed
         * test of its own. It exits 0 also when the test fails: the bake's warm-up runs it at the base commit, and
         * takes a non-zero exit without a build tool's progress for a build that died before any test ran.
         */
        const val TEST_COMMAND = "if cmp -s feature.txt feature.test; then echo '==== 2 passed in 0.01s ===='; " +
            "else echo '==== 1 failed, 1 passed in 0.01s ===='; fi"

        val TEST_PATCH = """
            diff --git a/feature.test b/feature.test
            new file mode 100644
            --- /dev/null
            +++ b/feature.test
            @@ -0,0 +1 @@
            +done

        """.trimIndent()

        val CODE_PATCH = """
            diff --git a/feature.txt b/feature.txt
            new file mode 100644
            --- /dev/null
            +++ b/feature.txt
            @@ -0,0 +1 @@
            +done

        """.trimIndent()
    }
}
