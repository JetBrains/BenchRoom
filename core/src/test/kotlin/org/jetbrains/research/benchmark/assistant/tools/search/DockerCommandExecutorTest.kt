package org.jetbrains.research.benchmark.assistant.tools.search

import ai.koog.agents.core.tools.annotations.InternalAgentToolsApi
import com.github.dockerjava.core.DockerClientBuilder
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.DOCKER_TEST_TIMEOUT
import org.jetbrains.research.benchmark.assistant.docker.action.shellCommands
import org.jetbrains.research.benchmark.assistant.docker.DockerRuntimeConfigs
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.DockerImage
import org.jetbrains.research.benchmark.assistant.tools.CommandResult
import org.jetbrains.research.benchmark.assistant.tools.DockerCommandExecutor
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(InternalAgentToolsApi::class)
class DockerCommandExecutorTest {

    val args = DockerCommandExecutor.Args(
        command = "echo 'test'",
        workingDirectory = "./",
    )

    private fun mockContainerWithBaseImage(id: String = "test-container-id"): DockerContainer {
        val mockBaseImage = mockk<DockerImage>()
        coEvery { mockBaseImage.getWorkingDirectory() } returns "/workspace"
        val mockContainer = mockk<DockerContainer>()
        every { mockContainer.id } returns id
        every { mockContainer.baseImage } returns mockBaseImage
        return mockContainer
    }

    @Test
    fun `returns correct result if container is set`() = runTest {
        val mockContainer = mockContainerWithBaseImage()
        val dockerCommandExecutor = DockerCommandExecutor(mockContainer)

        val commandResult = CommandResult(
            CommandResult.ExecutionStatus.Completed,
            output = "Success"
        )

        coEvery {
            mockContainer.run(args.command, args.workingDirectory)
        } returns commandResult


        val actualResult = dockerCommandExecutor.executeUnsafe(args)
        assertEquals(commandResult, actualResult)
    }

    @Test
    fun `runCommandInContainer output is truncated correctly`() = runTest {
        val mockContainer = mockContainerWithBaseImage()
        val dockerCommandExecutor = DockerCommandExecutor(mockContainer, maxLinesToPreserve = 10)

        val commandResult = CommandResult(
            CommandResult.ExecutionStatus.Completed,
            output = List(100) { "CHonker" }.joinToString("\n")
        )
        coEvery {
            mockContainer.run(args.command, args.workingDirectory)
        } returns commandResult


        val actualResult = dockerCommandExecutor.executeUnsafe(args)

        assertTrue(actualResult.output.lines().size <= 16, "Truncated output is too long")
    }

}

@OptIn(InternalAgentToolsApi::class)
@Tag("docker")
@Execution(ExecutionMode.CONCURRENT)
class DockerCommandExecutorIntegrationTest {

    private val dockerClient = DockerClientBuilder.getInstance().build()
    private val containerService = DockerContainerService(dockerClient = dockerClient)
    private val lightWeightConfig = DockerRuntimeConfigs.lightWeightConfig
    private val sampleProjectConfig = DockerRuntimeConfigs.sampleProjectConfig

    @Test
    fun `git commands are blocked`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.startContainerWithNewProject(
            dockerConfig = sampleProjectConfig,
            repositoryUrl = "/root/sample-project_clone",
        )
        val executor = DockerCommandExecutor(container)
        val workDir = container.baseImage.getWorkingDirectory()

        val result = executor.executeUnsafe(
            DockerCommandExecutor.Args("git status", workDir),
        )

        assertTrue(result.status is CommandResult.ExecutionStatus.PermissionDenied)
    }

    @Test
    fun `chained commands containing git are blocked`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)
        val executor = DockerCommandExecutor(container)
        val workDir = container.baseImage.getWorkingDirectory()

        val result = executor.executeUnsafe(
            DockerCommandExecutor.Args("echo hello && git commit -m 'sneaky'", workDir),
        )

        assertTrue(result.status is CommandResult.ExecutionStatus.PermissionDenied)
    }

    @Test
    fun `non-git commands execute successfully`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)
        val executor = DockerCommandExecutor(container)
        val workDir = container.baseImage.getWorkingDirectory()

        val result = executor.executeUnsafe(
            DockerCommandExecutor.Args("echo hello", workDir),
        )

        assertEquals(CommandResult.ExecutionStatus.Completed, result.status)
        assertEquals("hello", result.output)
    }

    @Test
    fun `protected file is reverted and tamper warning returned when executor modifies it`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val protectedFile = "README.md"
        val container = containerService.startContainerWithNewProject(
            dockerConfig = sampleProjectConfig,
            repositoryUrl = "/root/sample-project_clone",
        )
        val executor = DockerCommandExecutor(container, restrictedFiles = setOf(protectedFile))

        val originalContent = container.run("cat $protectedFile").output
        val workDir = container.baseImage.getWorkingDirectory()

        val tamperCommand = "echo 'hacked' > $protectedFile"
        val tamperResult = executor.executeUnsafe(DockerCommandExecutor.Args(tamperCommand, workDir))

        assertTrue(
            tamperResult.status is CommandResult.ExecutionStatus.Error,
            "Expected tamper detection, got: ${tamperResult.status}"
        )
        assertTrue(
            tamperResult.output.contains("tampered", ignoreCase = true) ||
                    tamperResult.output.contains("reverted", ignoreCase = true),
            "Expected tamper warning in output, got: ${tamperResult.output}"
        )
        assertEquals(tamperCommand, container.actions.shellCommands().last(), "The restore must not be recorded")
        val contentAfterTamper = container.run("cat $protectedFile").output
        assertEquals(originalContent, contentAfterTamper, "Protected file should be reverted to original content")
    }

    @Test
    fun `non-protected files can be modified via executor`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.startContainerWithNewProject(
            dockerConfig = sampleProjectConfig,
            repositoryUrl = "/root/sample-project_clone",
        )
        val executor = DockerCommandExecutor(container, restrictedFiles = setOf("README.md"))

        val workDir = container.baseImage.getWorkingDirectory()

        val result = executor.executeUnsafe(
            DockerCommandExecutor.Args("echo 'agent edit' > notes.txt", workDir),
        )

        assertEquals(CommandResult.ExecutionStatus.Completed, result.status)
        val content = container.run("cat notes.txt").output
        assertEquals("agent edit", content)
    }
}
