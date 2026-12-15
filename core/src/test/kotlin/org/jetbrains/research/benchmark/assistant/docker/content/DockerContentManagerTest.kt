package org.jetbrains.research.benchmark.assistant.docker.content

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.DOCKER_TEST_TIMEOUT
import org.jetbrains.research.benchmark.assistant.agent.micro.docker.ContentRepairerResult
import org.jetbrains.research.benchmark.assistant.agent.micro.docker.DockerContentRepairer
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgent
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgentResult
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerImageConfig
import org.jetbrains.research.benchmark.assistant.docker.DockerRuntimeConfigs
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.InMemoryValidationMemory
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidationResult
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidationRuntimeReport
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidator
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.BASE_COMMIT
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.failToPassAndPassToPassTestPatch
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.testedCodePatch
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyCodeChangeBuilder
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyExecutionValidationConfig
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyRepositoryBuilder
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyTaskBuilder
import org.jetbrains.research.benchmark.assistant.testutils.applyAndRevertPatches
import org.jetbrains.research.benchmark.assistant.util.testoutput.HeuristicTestOutputClassifier
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.time.Clock

/** Everything is real except the LLM, which answers the repairer's prompt with a scripted repair. */
@Tag("docker")
@Execution(ExecutionMode.CONCURRENT)
class DockerContentManagerTest {

    private val containerService = DockerContainerService()

    @AfterEach
    fun cleanUp() = runTest { containerService.removeOwnContainers() }

    @Test
    fun `a Dockerfile that validates on the first attempt is accepted without calling the LLM`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val llm = RepairingFakeLLM(canBeRepaired = true)

        val result = manager(llm).validateAccepted(acceptedResult(setupCommands = listOf("mvn compile")), instanceId = "content-manager-first-attempt")

        assertIs<ValidDockerfile>(result)
        assertEquals(emptyList(), llm.repairPrompts, "The repairer must not be called for a valid Dockerfile")
    }

    @Test
    fun `a Dockerfile that fails validation is repaired and validated again`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val llm = RepairingFakeLLM(canBeRepaired = true)

        val result = manager(llm).validateAccepted(acceptedWithBreakingSetup, instanceId = "content-manager-repaired")

        assertIs<ValidDockerfile>(result, "Expected the repaired Dockerfile to validate")
        assertFalse(result.content.contains(BREAKING_SETUP_COMMAND), "Repaired Dockerfile still contains the breaking command")
        // The fake answer leaves out the init script's last two lines; the repairer has to restore them.
        assertContains(result.content, "touch /tmp/project-setup-complete\nexec \"\$@\"\nSETTINGS")

        assertEquals(1, llm.repairPrompts.size)
        val repairerInput = llm.repairPrompts.single()
        assertContains(repairerInput, BREAKING_SETUP_COMMAND)
        assertContains(repairerInput, "Compilation failed for command: mvn test-compile")
        // The Dockerfile in the same prompt also contains the clone and setup commands, so look only at
        // the history section, and at a revert command, which never reaches the Dockerfile.
        assertContains(repairerInput, EXECUTED_COMMANDS_HEADER)
        val history = repairerInput.substringAfter(EXECUTED_COMMANDS_HEADER)
        assertContains(history, "git restore -- ")
        assertContains(history, "git fetch --depth 1 origin $BASE_COMMIT")
        assertContains(history, "mvn compile")
    }

    @Test
    fun `validation fails when the repairer cannot repair the Dockerfile`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val llm = RepairingFakeLLM(canBeRepaired = false)

        // With a single attempt, one repair prompt would not show that the loop stopped.
        val result = manager(llm, maxRepairAttempts = 2)
            .validateAccepted(acceptedWithBreakingSetup, instanceId = "content-manager-unrepairable")

        assertIs<InvalidDockerfile>(result)
        assertContains(result.content, BREAKING_SETUP_COMMAND)
        assertEquals(1, llm.repairPrompts.size)
    }

    private fun manager(llm: PromptExecutor, maxRepairAttempts: Int = 2) = DockerContentManagerImpl(
        validator = ContainerValidator(HeuristicTestOutputClassifier()),
        repairer = DockerContentRepairer(handler = {}, executor = llm, maxRepairAttempts = maxRepairAttempts),
    )

    /**
     * Validates the task with the real [ExecutionValidator] on real Docker and a scripted agent, then validates the
     * Dockerfile from its report after the same JSON round trip as in the pipeline. The agent's container is removed
     * before the Dockerfile is validated, as in production.
     */
    private suspend fun DockerContentManager.validateAccepted(accepted: ExecutionValidationAgentResult.Accepted, instanceId: String): ValidatedDockerfile {
        // The generated Dockerfile starts with the base image's own Dockerfile. The calculator one copies
        // a local zip that container B's build context lacks, so refer to the built image by tag instead.
        DockerRuntimeConfigs.calculatorImage.build()
        val byTag = Files.createTempDirectory("calculator-by-tag")
        byTag.resolve("Dockerfile").writeText("FROM ${DockerRuntimeConfigs.calculatorImage.tag}:latest\n")
        val validator = ExecutionValidator(
            dockerConfig = DockerConfig(
                image = DockerImageConfig(
                    dockerfileDirectory = byTag.toString(),
                    dockerImageTag = "calculator-by-tag",
                    agentExplanation = null,
                    buildPlatform = null,
                ),
                mounts = emptyList(),
                postCloneScript = null,
                isDockerInDocker = false,
            ),
            containerService = containerService,
            executionValidationAgent = ScriptedAgent(accepted),
            executionValidationConfig = dummyExecutionValidationConfig(),
            memory = InMemoryValidationMemory(),
        )
        // runTest's virtual clock would let the validator's 100-minute agent timeout expire at once while it waits
        // for Docker; on Dispatchers.IO the timeout counts real time.
        val task = calculatorTask(changeId = instanceId)
        val result = withContext(Dispatchers.IO) { validator.validate(task) }
        val report = assertIs<ExecutionValidationResult.Accepted>(result, "The task should be accepted").report
        val json = Json { encodeDefaults = true }
        val persisted = json.decodeFromString(ExecutionValidationRuntimeReport.serializer(), json.encodeToString(ExecutionValidationRuntimeReport.serializer(), report))
        return validate(task, persisted, containerService)
    }

    private fun calculatorTask(changeId: String) = dummyTaskBuilder(
        owner = "calculator",
        repoName = "calculator",
        changeId = changeId,
        repository = dummyRepositoryBuilder("calculator", "calculator", commit = BASE_COMMIT, httpUrl = "/root/calculator"),
        pullRequest = dummyCodeChangeBuilder(changeId, codePatch = testedCodePatch, testPatch = failToPassAndPassToPassTestPatch),
    )

    /** Does in its container what the agent would: applies and reverts both patches, then compiles. */
    private class ScriptedAgent(private val accepted: ExecutionValidationAgentResult.Accepted) : ExecutionValidationAgent {
        override suspend fun execute(
            container: DockerContainer,
            taskBuilder: SWETaskBuilder,
            setupCommands: Map<String, List<String>>?,
        ): ExecutionValidationAgentResult {
            container.applyAndRevertPatches(failToPassAndPassToPassTestPatch, testedCodePatch)
            container.run("mvn compile")
            return accepted
        }
    }

    /**
     * The repair removes [BREAKING_SETUP_COMMAND] and the last two lines from the init script in the
     * prompt.
     */
    private class RepairingFakeLLM(private val canBeRepaired: Boolean) : PromptExecutor() {
        val repairPrompts = mutableListOf<String>()

        override suspend fun execute(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): List<Message.Response> {
            val input = prompt.messages.filterIsInstance<Message.User>().joinToString("\n") { it.content }
            repairPrompts += input
            val answer = if (canBeRepaired) {
                val initScript = checkNotNull(GeneratedDockerfile.fromDockerfileString(input).initScript) {
                    "The repairer prompt does not contain the init script"
                }
                ContentRepairerResult(
                    canBeRepaired = true,
                    repairedInitScript = initScript.lines()
                        .filterNot { it == BREAKING_SETUP_COMMAND }
                        .dropLast(2)
                        .joinToString("\n"),
                )
            } else {
                ContentRepairerResult(canBeRepaired = false, repairedInitScript = "")
            }
            val json = Json.encodeToString(ContentRepairerResult.serializer(), answer)
            return listOf(Message.Assistant(json, ResponseMetaInfo.create(Clock.System)))
        }

        override fun executeStreaming(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): Flow<StreamFrame> =
            throw UnsupportedOperationException()

        override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
            throw UnsupportedOperationException()

        override fun close() = Unit
    }

    companion object {
        private const val EXECUTED_COMMANDS_HEADER = "The executed commands by EV Agent"

        // Never run in the recorded container, so the init script keeps the agent's order and runs it
        // after `mvn compile`. The container still starts, and every later Maven call fails.
        private const val BREAKING_SETUP_COMMAND = "echo broken >> pom.xml"

        private val acceptedWithBreakingSetup = acceptedResult(setupCommands = listOf("mvn compile", BREAKING_SETUP_COMMAND))

        private fun acceptedResult(setupCommands: List<String>) = ExecutionValidationAgentResult.Accepted(
            failToPass = listOf(TestSuite(
                name = "ProductTest",
                executionCommand = "mvn test -Dtest=ProductTest",
                testCompilationCommand = "mvn test-compile",
            )),
            passToPass = listOf(TestSuite(
                name = "SumTest",
                executionCommand = "mvn test -Dtest=SumTest",
                testCompilationCommand = "mvn test-compile",
            )),
            setupCommands = mapOf("" to setupCommands),
        )
    }
}
