package org.jetbrains.research.benchmark.assistant.execution

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgent
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationMemoryStorage
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgentResult
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.InMemoryValidationMemory
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.RejectionReason
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CloneMethod
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerImageConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MountConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.docker.CommitNotFetchableException
import org.jetbrains.research.benchmark.assistant.docker.GitCredentialMissingException
import org.jetbrains.research.benchmark.assistant.docker.DockerRuntimeConfig
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.DockerRuntimeConfigs
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyCodeChangeBuilder
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyExecutionValidationConfig
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyRepositoryBuilder
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyTaskBuilder
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExecutionValidatorTest {

    @Test
    fun `validates code patch exists`() = runTest {
        val taskBuilder = dummyTaskBuilder(pullRequest = dummyCodeChangeBuilder(codePatch = null))
        assertThrows<IllegalStateException> { executionValidator().validate(taskBuilder) }
    }

    @Test
    fun `validates test patch exists`() = runTest {
        val taskBuilder = dummyTaskBuilder(pullRequest = dummyCodeChangeBuilder(testPatch = null))
        assertThrows<IllegalStateException> { executionValidator().validate(taskBuilder) }
    }

    @Test
    fun `validates httpUrl exists`() = runTest {
        val taskBuilder = dummyTaskBuilder(repository = dummyRepositoryBuilder(httpUrl = null))
        assertThrows<IllegalStateException> { executionValidator().validate(taskBuilder) }
    }

    @Test
    fun `validates sshUrl exists`() = runTest {
        val taskBuilder = dummyTaskBuilder(
            repository = dummyRepositoryBuilder(sshUrl = null)
        )
        assertThrows<IllegalStateException> { executionValidator(cloneMethod = CloneMethod.SSH).validate(taskBuilder) }
    }

    @Test
    fun `validates base commit exists`() = runTest {
        val taskBuilder = dummyTaskBuilder(repository = dummyRepositoryBuilder(commit = null))
        assertThrows<IllegalStateException> { executionValidator().validate(taskBuilder) }
    }

    @Test
    fun `returns the agent's rejection reason`() = runTest {
        val result = executionValidator(rejected(RejectionReason.ProjectSetupFailed("no JDK"))).validate(dummyTaskBuilder())

        assertEquals(ExecutionValidationResult.Rejected(RejectionReason.ProjectSetupFailed("no JDK")), result)
    }

    @Test
    fun `returns what happened in the container when the agent accepts`() = runTest {
        val taskBuilder = dummyTaskBuilder(tests = null)
        val failToPassTests = listOf(TestSuite(name = "test1", executionCommand = "mvn test -DTest=test1"))
        val passToPassTests = listOf(TestSuite(name = "test2", executionCommand = "mvn test -DTest=test2"))
        val setupCommands = mapOf("" to listOf("mvn install"))

        val result = executionValidator(acceptedResult(failToPassTests, passToPassTests, setupCommands)).validate(taskBuilder)

        val report = assertIs<ExecutionValidationResult.Accepted>(result).report
        assertEquals(failToPassTests, report.failToPass)
        assertEquals(passToPassTests, report.passToPass)
        assertEquals(setupCommands, report.setupCommands)
        assertNull(taskBuilder.tests, "The task's tests are set once its Dockerfile is accepted")
    }

    @Test
    fun `remembers nothing of a rejection`() = runTest {
        val memory = InMemoryValidationMemory()
        val taskBuilder = dummyTaskBuilder()

        executionValidator(rejected(RejectionReason.NoTestsFound), memory = memory).validate(taskBuilder)

        assertNull(memory.getStatus(taskBuilder.instanceId, ValidationStrategy.SWE_BENCH))
    }

    @Test
    fun `setup commands of a rejected task are reused by another task in the same repo`() = runTest {
        val setupCommands = mapOf("" to listOf("mvn clean install"))
        val memory = InMemoryValidationMemory()
        executionValidator(rejected(RejectionReason.TestsFailedToCompile, setupCommands), memory = memory).validate(dummyTaskBuilder(changeId = "1"))
        val agent = FakeExecutionValidationAgent(result = acceptedResult())

        executionValidator(agent = agent, memory = memory).validate(dummyTaskBuilder(changeId = "2"))

        assertEquals(setupCommands, agent.seenSetupCommands)
    }

    @Test
    fun `returns Timeout result when execution exceeds timeout`() = runTest {
        val taskBuilder = dummyTaskBuilder()
        val timeout = 100.milliseconds
        val delay = 500.milliseconds
        val validator = executionValidator(
            result = acceptedResult(failToPass = emptyList(), setupCommands = emptyMap()),
            fakeAgentDelay = delay,
            timeout = timeout
        )
        val result = validator.validate(taskBuilder)
        assertEquals(ExecutionValidationResult.Rejected(RejectionReason.Timeout), result)
    }

    @Test
    fun `configured timeout allows longer execution and still enforces the limit without remembering rejection`() = runTest {
        for ((minutes, accepted) in listOf(150 to true, 201 to false)) {
            val memory = InMemoryValidationMemory()
            val task = dummyTaskBuilder()
            val containers = mockk<DockerContainerService>(relaxed = true)
            val validator = ExecutionValidator(
                dockerConfig = DockerRuntimeConfigs.lightWeightConfig.toCommon(),
                containerService = containers,
                executionValidationAgent = FakeExecutionValidationAgent(acceptedResult(), minutes.minutes),
                executionValidationConfig = dummyExecutionValidationConfig().copy(executionTimeoutMinutes = 200),
                memory = memory,
            )

            val result = validator.validate(task)

            if (accepted) assertIs<ExecutionValidationResult.Accepted>(result)
            else assertEquals(ExecutionValidationResult.Rejected(RejectionReason.Timeout), result)
            assertNull(memory.getStatus(task.instanceId, ValidationStrategy.SWE_BENCH))
            coVerify { containers.removeOwnContainers() }
        }
    }

    @Test
    fun `default execution timeout remains 100 minutes for other projects`() = runTest {
        val result = ExecutionValidator(
            dockerConfig = DockerRuntimeConfigs.lightWeightConfig.toCommon(),
            containerService = mockk<DockerContainerService>(relaxed = true),
            executionValidationAgent = FakeExecutionValidationAgent(acceptedResult(), 101.minutes),
            executionValidationConfig = dummyExecutionValidationConfig(),
            memory = InMemoryValidationMemory(),
        ).validate(dummyTaskBuilder())
        assertEquals(ExecutionValidationResult.Rejected(RejectionReason.Timeout), result)
    }

    @Test
    fun `selects HTTP URL when cloneMethod is HTTP`() = runTest {
        val taskBuilder = dummyTaskBuilder(
            repository = dummyRepositoryBuilder(
                httpUrl = "https://github.com/owner/repo.git",
            )
        )
        executionValidator(cloneMethod = CloneMethod.HTTP).validate(taskBuilder)
        assertEquals("https://github.com/owner/repo.git", taskBuilder.repository.url)
    }

    @Test
    fun `selects SSH URL when cloneMethod is SSH`() = runTest {
        val taskBuilder = dummyTaskBuilder(
            repository = dummyRepositoryBuilder(
                httpUrl = "https://github.com/owner/repo.git",
                sshUrl = "git@github.com:owner/repo.git"
            )
        )
        executionValidator(cloneMethod = CloneMethod.SSH).validate(taskBuilder)
        assertEquals("git@github.com:owner/repo.git", taskBuilder.repository.url)
    }

    @Test
    fun `does not break when returning reject without project setup commands`() = runTest {
        val taskBuilder = dummyTaskBuilder()
        val memory = InMemoryValidationMemory()
        val executionValidationAgent = FakeExecutionValidationAgent(
            result = rejected(RejectionReason.ProjectSetupFailed("")),
        )

        assertDoesNotThrow {
            executionValidator(agent = executionValidationAgent, memory = memory).validate(taskBuilder)
        }
    }

    @Test
    fun `setup commands discovered by one task are reused by another task in the same repo`() = runTest {
        val setupCommands = mapOf("" to listOf("mvn clean install"))
        val memory = InMemoryValidationMemory()
        val agent = FakeExecutionValidationAgent(result = acceptedResult(setupCommands = setupCommands))

        executionValidator(agent = agent, memory = memory).validate(dummyTaskBuilder(changeId = "1"))
        assertNull(agent.seenSetupCommands)

        executionValidator(agent = agent, memory = memory).validate(dummyTaskBuilder(changeId = "2"))
        assertEquals(setupCommands, agent.seenSetupCommands)
    }

    @Test
    fun `rejects a task whose commit cannot be fetched without remembering it or running the agent`() = runTest {
        val taskBuilder = dummyTaskBuilder()
        val memory = InMemoryValidationMemory()
        val agent = FakeExecutionValidationAgent(acceptedResult())
        val containerService = mockk<DockerContainerService>(relaxed = true)
        coEvery { containerService.startContainerWithNewProject(any<DockerConfig>(), any(), any()) } throws
            CommitNotFetchableException("abc123", "https://example.com/repo.git", withCredential = false, gitOutput = "fatal: could not read Username")

        val result = executionValidator(containerService = containerService, memory = memory, agent = agent).validate(taskBuilder)

        val reason = assertIs<RejectionReason.CommitNotFetchable>(assertIs<ExecutionValidationResult.Rejected>(result).reason)
        assertContains(reason.comments, "abc123")
        assertContains(reason.comments, "HTTPS without a git credential")
        assertContains(reason.comments, "could not read Username")
        assertNull(memory.getStatus(taskBuilder.instanceId, ValidationStrategy.SWE_BENCH), "A later run with credentials or a newer image must try it again")
        assertFalse(agent.executed)
        coVerify { containerService.removeOwnContainers() }
    }

    @Test
    fun `rejects a task whose git credential lacks a variable without remembering it or running the agent`() = runTest {
        val taskBuilder = dummyTaskBuilder()
        val memory = InMemoryValidationMemory()
        val agent = FakeExecutionValidationAgent(acceptedResult())
        val containerService = mockk<DockerContainerService>(relaxed = true)
        coEvery { containerService.startContainerWithNewProject(any<DockerConfig>(), any(), any()) } throws
            GitCredentialMissingException("git.example.com", listOf("GIT_TOKEN"))

        val result = executionValidator(containerService = containerService, memory = memory, agent = agent).validate(taskBuilder)

        val reason = assertIs<RejectionReason.GitCredentialMissing>(assertIs<ExecutionValidationResult.Rejected>(result).reason)
        assertContains(reason.comments, "git.example.com")
        assertContains(reason.comments, "GIT_TOKEN")
        assertEquals("git_credential_missing", reason.toString())
        assertNull(memory.getStatus(taskBuilder.instanceId, ValidationStrategy.SWE_BENCH), "A run with the variable set must try it again")
        assertFalse(agent.executed)
    }

    @Test
    fun `leaves the status of accepted tasks to be saved once they are in the dataset`() = runTest {
        val memory = InMemoryValidationMemory()
        val taskBuilder = dummyTaskBuilder()

        executionValidator(result = acceptedResult(), memory = memory).validate(taskBuilder)

        assertNull(memory.getStatus(taskBuilder.instanceId, ValidationStrategy.SWE_BENCH))
    }

    @Test
    fun `an accepted task is marked with the strategy it was validated under`() = runTest {
        val taskBuilder = dummyTaskBuilder()

        executionValidator(result = acceptedResult(), validationStrategy = ValidationStrategy.BUILDABLE_CHECK).validate(taskBuilder)

        assertEquals(ValidationStrategy.BUILDABLE_CHECK, taskBuilder.strategy)
    }

    @Test
    fun `a rejected task is given no accepted strategy`() = runTest {
        val taskBuilder = dummyTaskBuilder()

        executionValidator(rejected(RejectionReason.ProjectSetupFailed(""))).validate(taskBuilder)

        assertNull(taskBuilder.strategy)
    }

    private fun executionValidator(
        result: ExecutionValidationAgentResult = rejected(RejectionReason.ProjectSetupFailed("")),
        dockerConfig: DockerRuntimeConfig = DockerRuntimeConfigs.lightWeightConfig,
        containerService: DockerContainerService = mockk<DockerContainerService>(relaxed = true),
        fakeAgentDelay: Duration = Duration.ZERO,
        cloneMethod: CloneMethod = CloneMethod.HTTP,
        validationStrategy: ValidationStrategy = ValidationStrategy.SWE_BENCH,
        timeout: Duration = 30.minutes,
        memory: ExecutionValidationMemoryStorage = InMemoryValidationMemory(),
        agent: ExecutionValidationAgent = FakeExecutionValidationAgent(result, fakeAgentDelay),
    ) = ExecutionValidator(
        dockerConfig = dockerConfig.toCommon(),
        containerService = containerService,
        executionValidationAgent = agent,
        executionValidationConfig = dummyExecutionValidationConfig(cloneMethod, validationStrategy),
        timeout = timeout,
        memory = memory,
    )

}

private fun acceptedResult(
    failToPass: List<TestSuite> = listOf(TestSuite("test1", "mvn test -DTest=test1")),
    passToPass: List<TestSuite> = emptyList(),
    setupCommands: Map<String, List<String>> = mapOf("" to listOf("install everything"))
): ExecutionValidationAgentResult = ExecutionValidationAgentResult.Accepted(
    failToPass = failToPass,
    passToPass = passToPass,
    setupCommands = setupCommands
)

private fun rejected(reason: RejectionReason, setupCommands: Map<String, List<String>>? = null) =
    ExecutionValidationAgentResult.Rejected(reason, setupCommands)

// The Dockerfile directory is not exposed by DockerImage, but ExecutionValidator never reads it:
// it only passes the config on to the container service, which these tests mock.
private fun DockerRuntimeConfig.toCommon() = DockerConfig(
    image = DockerImageConfig(
        dockerfileDirectory = "",
        dockerImageTag = image.tag,
        agentExplanation = image.agentExplanation,
        buildPlatform = null,
    ),
    mounts = mounts.map { (machinePath, containerPath) -> MountConfig(machinePath, containerPath, createIfNotExists = false) },
    postCloneScript = postCloneScript?.toString(),
    isDockerInDocker = isDockerInDocker,
)

private class FakeExecutionValidationAgent(
    val result: ExecutionValidationAgentResult,
    val delay: Duration = Duration.ZERO,
): ExecutionValidationAgent {
    var seenSetupCommands: Map<String, List<String>>? = null
    var executed = false

    override suspend fun execute(
        container: DockerContainer,
        taskBuilder: SWETaskBuilder,
        setupCommands: Map<String, List<String>>?
    ): ExecutionValidationAgentResult {
        seenSetupCommands = setupCommands
        executed = true

        if (delay > Duration.ZERO) {
            delay(delay)
        }
        return result
    }

}
