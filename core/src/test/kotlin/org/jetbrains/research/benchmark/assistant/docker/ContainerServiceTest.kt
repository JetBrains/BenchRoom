package org.jetbrains.research.benchmark.assistant.docker

import com.github.dockerjava.api.DockerClient
import com.github.dockerjava.core.DockerClientBuilder
import io.mockk.every
import io.mockk.spyk
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.jetbrains.research.benchmark.assistant.DOCKER_TEST_TIMEOUT
import org.jetbrains.research.benchmark.assistant.docker.action.ContainerAction
import org.jetbrains.research.benchmark.assistant.docker.content.DockerfileContentGenerator
import org.jetbrains.research.benchmark.assistant.docker.ssh.UnavailableSSHAgent
import org.jetbrains.research.benchmark.assistant.tasks.builder.CodeChangeBuilder
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.BASE_COMMIT
import org.jetbrains.research.benchmark.assistant.testutils.serviceContainers
import org.jetbrains.research.benchmark.assistant.tools.CommandResult
import org.jetbrains.research.benchmark.assistant.util.getDockerHubToken
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@Tag("docker")
@Execution(ExecutionMode.CONCURRENT)
class ContainerServiceTest {
    private companion object {
        const val SAMPLE_PROJECT_COMMIT = "82e973868a8e724a83f95119dc95e5188bc25ebb"
    }

    private val dockerClient: DockerClient = DockerClientBuilder.getInstance().build()
    private val containerServiceId = "container-service-test-${UUID.randomUUID()}"
    private val containerService = DockerContainerService(dockerClient = dockerClient, containerServiceId = containerServiceId)

    @AfterEach
    fun cleanUp() = runTest { containerService.removeOwnContainers() }

    private val lightWeightConfig = DockerRuntimeConfigs.lightWeightConfig

    private val sampleProjectDockerfilePath = Paths.get(javaClass.getResource("/dockerfiles/sample-project")!!.path)
    private val examplePostCloneScript = Paths.get(javaClass.getResource("/dockerfiles/sample-project/testscript.sh")!!.path)

    private val zxingConfig = DockerRuntimeConfig(DockerImage.fromDockerfile(
        tag = "zxing_test",
        dockerfilePath = Paths.get(javaClass.getResource("/dockerfiles/zxing")!!.path),
    ))
    private val zxingBaseCommitHash = "474f4bb5a0c5ca0f200df4a8cafc1b99c8f24397"

    private val sampleProjectImage = DockerImage.fromDockerfile(
        tag = "sample-project-test",
        dockerfilePath = sampleProjectDockerfilePath
    )

    private val sampleProjectConfigWithPostCloneScript = DockerRuntimeConfig(
        image = sampleProjectImage,
        postCloneScript = examplePostCloneScript
    )

    private val sampleProjectConfig = DockerRuntimeConfig(sampleProjectImage)

    @Test
    fun `createAndStartContainer starts new container`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)
        assertContainerRunning(container)
    }

    @Test
    fun `createAndStartContainer twice starts two containers`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container1 = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)
        val container2 = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)

        assertContainerRunning(container1)
        assertContainerRunning(container2)
        assertNotEquals(container1, container2)
    }

    @Test
    fun `startContainerWithNewProject clones the project`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.startContainerWithNewProject(
            dockerConfig = sampleProjectConfig,
            repositoryUrl = "/root/sample-project_clone",
        )

        // Project is cloned
        val checkFilePresentCommand = "cat README.md"
        val checkFilePresentCommandResult = container.run(checkFilePresentCommand)
        assertEquals(CommandResult.ExecutionStatus.Completed, checkFilePresentCommandResult.status,
            "Project is not installed: ${checkFilePresentCommandResult.output}")

    }

    @Test
    fun `startContainerWithNewProject clones checks out proper commit`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val commitHash = SAMPLE_PROJECT_COMMIT
        val container = containerService.startContainerWithNewProject(
            dockerConfig = sampleProjectConfig,
            repositoryUrl = "/root/sample-project_clone",
            commitHash = commitHash
        )

        val checkCommitHashCommand = "git rev-parse --short HEAD"
        val commandResult = container.run(checkCommitHashCommand)
        assertEquals(
            commitHash.take(7), commandResult.output,
            "Commit was not checked out")

    }

    @Test
    fun `checkoutProject checks out the commit when the repository is in the image`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val commitHash = SAMPLE_PROJECT_COMMIT
        val container = containerService.createAndStartContainer(sampleProjectConfig)
        // Simulates an image that already contains the repository in its working directory.
        container.run("git clone -q /root/sample-project_clone .")

        container.checkoutProject("/root/sample-project_clone", commitHash)

        assertEquals(commitHash.take(7), container.run("git rev-parse --short HEAD").output, "Commit was not checked out")
        assertEquals(1, container.actions.count { it is ContainerAction.Checkout })
    }

    @Test
    fun `checkoutProject throws when the commit is neither in the image nor fetchable`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(sampleProjectConfig)
        container.run("git clone -q /root/sample-project_clone .")

        assertThrows<CommitNotFetchableException> {
            container.checkoutProject("/root/sample-project_clone", "0000000000000000000000000000000000000000")
        }
        assertTrue(container.actions.none { it is ContainerAction.Checkout }, "The failed checkout was recorded")
    }

    @Test
    fun `envPassthrough copies host environment variables into the container`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val hostUser = System.getenv("USER")
        assumeTrue(hostUser != null, "USER is not set on the host")
        val config = DockerRuntimeConfig(image = lightWeightConfig.image, envPassthrough = listOf("USER", "BENCHROOM_UNSET_TEST_VAR"))

        val container = containerService.createAndStartContainer(config)

        assertEquals(hostUser, container.run("printenv USER").output)
        assertNotEquals(CommandResult.ExecutionStatus.Completed, container.run("printenv BENCHROOM_UNSET_TEST_VAR").status)
    }

    @Test
    fun `startContainerWithNewProject runs post-clone script`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.startContainerWithNewProject(
            dockerConfig = sampleProjectConfigWithPostCloneScript,
            repositoryUrl = "/root/sample-project_clone",
        )

        val readCreatedFileResult = container.run("cat created-by-post-clone-script.txt")
        println(readCreatedFileResult.output)
        assertEquals(CommandResult.ExecutionStatus.Completed, readCreatedFileResult.status)
    }

    @Test
    fun `startContainerWithNewProject throws exception when project is not found`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        assertThrows<FailedToCloneProjectException> {
            containerService.startContainerWithNewProject(
                dockerConfig = lightWeightConfig,
                repositoryUrl = "/does_not_exist",
            )
        }
    }

    @Test
    fun `createAndStartContainer does not configure ssh if unavailable`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val containerService = DockerContainerService(sshAgent = UnavailableSSHAgent())
        val container = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)

        val result = container.run($$"echo $SSH_AUTH_SOCK")
        assertEquals("", result.output)
    }

    @Test
    fun `running command in container returns expected result (good case)`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)
        val commandResult = container.run("echo 'test'")
        assertEquals(CommandResult.ExecutionStatus.Completed, commandResult.status)
        assertEquals("test", commandResult.output)
    }

    @Test
    fun `running command in container returns expected result (bad case)`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)
        val commandResult = container.run("ls nonExistentDirectory")
        val errorMessage= "ls: cannot access 'nonExistentDirectory': No such file or directory"
        assertTrue(
            commandResult.status is CommandResult.ExecutionStatus.Error,
        )
        assertEquals(
            errorMessage,
            commandResult.output
        )
    }

    @Test
    fun `running command in container works concurrently`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container1 = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)
        val container2 = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)

        container1.run("touch test.txt")
        val container2CommandResult = container2.run("cat test.txt")
        val container1CommandResult =  container1.run("cat test.txt")

        val expectedContainer2CommandResult = CommandResult(
            CommandResult.ExecutionStatus.Error(""),
            "cat: test.txt: No such file or directory"
        )
        val expectedContainer1CommandResult = CommandResult(
            CommandResult.ExecutionStatus.Completed,
            ""
        )
        assertEquals(expectedContainer1CommandResult, container1CommandResult)
        assertEquals(expectedContainer2CommandResult, container2CommandResult)
    }

    @Test
    fun `runCommandInContainer runs in default work directory`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)
        val commandResult = container.run("pwd")
        assertEquals(lightWeightConfig.image.getWorkingDirectory(), commandResult.output)
    }

    @Test
    fun `runCommandInContainer runs can run in other directory`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)
        val commandResult = container.run("pwd", "/root")
        assertEquals("/root", commandResult.output)
    }

    @Test
    fun `removeOwnContainers removes only containers managed by current service`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container1 = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)
        val containerService2 = DockerContainerService()
        val container2 = containerService2.createAndStartContainer(dockerConfig = lightWeightConfig)

        containerService2.removeOwnContainers()

        assertContainerRunning(container1)
        assertContainerIsRemoved(container2)
    }

    @Test
    fun `commitToImage creates new image from container state`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)
        container.run("touch test.txt")
        container.run("echo 'test content' > test.txt")

        // ensure the image does not exist before creating it
        val taskInstanceId = "benchmark-agent-commit-to-image-test"
        DockerImage.fromTag(taskInstanceId).remove()

        val dockerImage = container.commitToImage(repoTag = taskInstanceId)
        val dockerImageExists = dockerClient.listImagesCmd().exec().any { it.repoTags.contains(dockerImage.tag) }
        assertTrue(dockerImageExists, "Docker image with tag ${dockerImage.tag} should exist locally")

        // Clean up
        DockerImage.fromTag(taskInstanceId).remove()
    }

    @Test
    fun `apply patch applies the patch`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(dockerConfig = zxingConfig)
        container.run("git checkout $zxingBaseCommitHash")

        val codePatch = loadPatch("zxing__zxing-1870/full_patch.diff")

        container.applyPatch(codePatch)
        val changedFilePath = "core/src/main/java/com/google/zxing/client/result/EmailDoCoMoResultParser.java"
        val fileAfterCodePath = container.run("cat $changedFilePath").output

        val patchFileExistsResult = container.run("ls patch.diff", silent = true)
        assertNotEquals(CommandResult.ExecutionStatus.Completed, patchFileExistsResult.status, "patch.diff should be removed after applyPatch")

        val newlyIntroducedLine =
            "private static final Pattern EMAIL = Pattern.compile(\"^\" + EMAIL_LOCAL + \"@\" + EMAIL_DOMAIN + \"\$\");"
        assertContains(fileAfterCodePath, newlyIntroducedLine)
    }

    @Test
    fun `apply full patch does the same as applying code patch and test patch`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(dockerConfig = zxingConfig)
        container.run("git checkout $zxingBaseCommitHash")

        val taskId = "zxing__zxing-1870"
        val patch = loadPatch("$taskId/full_patch.diff")
        val codePatch = loadPatch("$taskId/code_patch.diff")
        val testPatch = loadPatch("$taskId/test_patch.diff")

        container.applyPatch(patch)
        val diffAfterFullPatch = container.run("git diff").output

        container.run("git restore .")

        container.applyPatch(codePatch)
        container.applyPatch(testPatch)
        val diffAfterCodeAndTestPatch = container.run("git diff").output
        assertEquals(diffAfterFullPatch, diffAfterCodeAndTestPatch)
    }


    @Test
    fun `apply invalid patch throws`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(dockerConfig = zxingConfig)
        container.run("git checkout 474f4bb5a0c5ca0f200df4a8cafc1b99c8f24397")

        val taskId = "zxing__zxing-1870"
        val codePatch = loadPatch("$taskId/code_patch.diff")

        val corruptedPatch = codePatch.substring(codePatch.length / 2)

        assertFailsWith<PatchApplicationException> { container.applyPatch(corruptedPatch) }
    }

    @Test
    fun `mounts are available inside container`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val tempFile1 = Files.createTempFile("test-mount-1-", ".txt")
        val tempFile2 = Files.createTempFile("test-mount-2-", ".txt")
        Files.writeString(tempFile1, "first-mount-content")
        Files.writeString(tempFile2, "second-mount-content")

        val config = DockerRuntimeConfig(
            image = lightWeightConfig.image,
            mounts = mapOf(
                tempFile1.toString() to "/mounted/test1.txt",
                tempFile2.toString() to "/mounted/test2.txt"
            )
        )
        val container = containerService.createAndStartContainer(config)

        val result1 = container.run("cat /mounted/test1.txt")
        val result2 = container.run("cat /mounted/test2.txt")
        assertEquals("first-mount-content", result1.output)
        assertEquals("second-mount-content", result2.output)
    }

    @Test
    // This test does not work properly with `runTest`, since the test time dispatcher will cause the timeout to trigger
    // right after the first blocking command. It will pass, but it does not check whether the commands are actually
    // interrupted. Therefore we need to use `runBlocking`.
    fun `container run is interruptable via coroutines`() = runBlocking {
        val container = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)
        val timeout = 1.seconds


        val startTime = System.currentTimeMillis()
        assertThrows<TimeoutCancellationException> {
            withTimeout(timeout) {
                container.run("sleep 5")
            }
        }
        val endTime = System.currentTimeMillis()
        val elapsedTime = endTime - startTime

        val timeOutWithMargin = timeout + 1.seconds
        assertTrue(
            actual = elapsedTime < timeOutWithMargin.inWholeMilliseconds,
            message = "Expected command to be interrupted within ${timeOutWithMargin}, but took ${elapsedTime}ms"
        )
    }

    @Test
    fun `revertFilesToHead only reverts specified files and preserves unrelated changes`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(dockerConfig = zxingConfig)
        container.run("git checkout $zxingBaseCommitHash")

        val taskId = "zxing__zxing-1870"
        val codePatch = loadPatch("$taskId/code_patch.diff")
        val testPatch = loadPatch("$taskId/test_patch.diff")

        // Apply both patches — touching 3 source files
        container.applyPatch(codePatch)
        container.applyPatch(testPatch)

        // Capture pre-revert content of one patched file to confirm it was modified
        val patchedFile = "core/src/main/java/com/google/zxing/client/result/EmailDoCoMoResultParser.java"
        val originalContent = container.run("git show HEAD:$patchedFile").output
        val patchedContent = container.run("cat $patchedFile").output
        assertNotEquals(originalContent, patchedContent, "File should be modified after applying patch")

        // Simulate agent work: an unrelated file written outside the patch (e.g. a generated build artifact)
        container.run("echo 'agent work' > agent-generated.txt")

        val filesModifiedInPatch: Set<String> = CodeChangeBuilder(taskId, codePatch, testPatch).modifiedFiles()
        container.revertFilesToHead(filesModifiedInPatch)

        // Patched files must be restored to HEAD
        val revertedContent = container.run("cat $patchedFile").output
        assertEquals(originalContent, revertedContent, "Patched file should be restored to HEAD after revert")

        // Agent's unrelated file must still be present
        assertAgentFilePreserved(container)
    }

    @Test
    fun `revertFilesToHead with empty set preserves all changes`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(dockerConfig = zxingConfig)
        container.run("git checkout $zxingBaseCommitHash")

        // Simulate agent work with no patches applied
        container.run("echo 'agent work' > agent-generated.txt")

        container.revertFilesToHead(filePaths = emptySet())

        // Nothing should be touched — agent file must survive
        assertAgentFilePreserved(container)
    }

    @Test
    fun `revertFilesToHead reverts tracked changes and removes untracked files`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.startContainerWithNewProject(
            dockerConfig = sampleProjectConfig,
            repositoryUrl = "/root/sample-project_clone",
        )

        val trackedFilePath = "README.md"
        val readmeAtHead = container.run("git show HEAD:$trackedFilePath").output
        container.run("echo 'modified' > $trackedFilePath")
        assertEquals("modified", container.run("cat $trackedFilePath").output)

        val untrackedFilePath = "untracked.txt"
        container.run("echo 'new file' > $untrackedFilePath")
        assertEquals(CommandResult.ExecutionStatus.Completed, container.run("cat untracked.txt").status)

        container.revertFilesToHead(filePaths = setOf(trackedFilePath, untrackedFilePath))

        assertEquals(readmeAtHead, container.run("cat README.md").output)
        val afterRevert = container.run("cat untracked.txt")
        assertTrue(
            afterRevert.status is CommandResult.ExecutionStatus.Error,
            "Untracked file should be removed after revert"
        )
    }

    @Test
    fun `scripts run in a login shell with stdout and stderr merged and the exit code kept`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = startContainer("validation-container-script", dockerfile = "FROM ${baseImage()}")

        val result = containerService.runScriptInContainer(
            container,
            "shopt -q login_shell && echo login-shell\necho to-stderr >&2\nexit 3",
        )

        assertEquals(3, result.exitCode)
        // Docker carries stdout and stderr separately, so their relative order is not guaranteed.
        assertEquals(setOf("login-shell", "to-stderr"), result.output.lines().filter { it.isNotEmpty() }.toSet())
        assertEquals("/root/agent-work\n", containerService.runScriptInContainer(container, "pwd").output)
    }

    @Test
    fun `a container that fails to start is removed even though its ID never came back`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val instanceId = "validation-container-start-failure"
        val build = containerService.buildImage(
            """
                FROM ${baseImage()}
                ENTRYPOINT ["/does-not-exist"]
            """.trimIndent(),
            imageTag(instanceId),
        )
        assertEquals(0, build.exitCode, build.output)

        assertFailsWith<Exception> { containerService.startValidationContainer(imageTag(instanceId)) }

        assertEquals(emptyList(), serviceContainers(containerServiceId), "The created container was left behind")
    }

    @Test
    fun `a container whose start is cancelled is removed and the cancellation reaches the caller`() = runBlocking {
        val instanceId = "validation-container-start-cancelled"
        val build = containerService.buildImage("FROM ${baseImage()}", imageTag(instanceId))
        assertEquals(0, build.exitCode, build.output)

        // Holds the start call until the caller has been cancelled, so cancellation hits while the
        // container exists but its ID has not been returned yet.
        val startEntered = CountDownLatch(1)
        val releaseStart = CountDownLatch(1)
        val dockerClient = spyk(DockerClientBuilder.getInstance().build())
        every { dockerClient.startContainerCmd(any()) } answers {
            startEntered.countDown()
            releaseStart.await()
            callOriginal()
        }
        val serviceId = "validation-container-cancelled-${UUID.randomUUID()}"
        val service = DockerContainerService(dockerClient = dockerClient, containerServiceId = serviceId)

        try {
            val start = async(Dispatchers.Default) { service.startValidationContainer(imageTag(instanceId)) }
            assertTrue(withContext(Dispatchers.IO) { startEntered.await(60, TimeUnit.SECONDS) }, "Container start was never reached")
            start.cancel()
            releaseStart.countDown()

            assertFailsWith<CancellationException> { start.await() }
            assertEquals(emptyList(), serviceContainers(serviceId), "The cancelled container was left behind")
        } finally {
            releaseStart.countDown()
            service.removeOwnContainers()
        }
    }



    @Test
    fun `a failed build reports the build output`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val result = containerService.buildImage(
            "FROM ${baseImage()}\nRUN echo building-step && false",
            imageTag("validation-container-build-failure"),
        )

        assertNotEquals(0, result.exitCode)
        assertTrue(
            result.output.startsWith("Creating docker image: ${imageTag("validation-container-build-failure")}\n"),
            "The build output should start by naming the image, was:\n${result.output.take(200)}"
        )
        assertContains(result.output, "building-step")
    }

    @Test
    fun `a Docker-in-Docker container without a project has its daemon running`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        assumeTrue(runCatching { getDockerHubToken() }.isSuccess, "A Docker-in-Docker container needs a Docker Hub token")
        val container = containerService.createAndStartContainer(dockerConfig = DockerRuntimeConfigs.dindConfig)

        assertEquals(listOf(ContainerAction.StartDockerDaemon), container.actions)
        val info = container.run("docker info")
        assertEquals(CommandResult.ExecutionStatus.Completed, info.status, info.output)
    }

    @Test
    fun `a Docker-in-Docker container whose daemon start is cancelled is removed and the cancellation reaches the caller`() = runBlocking {
        assumeTrue(runCatching { getDockerHubToken() }.isSuccess, "A Docker-in-Docker container needs a Docker Hub token")
        // The daemon start is the first command such a container runs, so holding the first exec holds the daemon
        // start until the caller has been cancelled.
        val execEntered = CountDownLatch(1)
        val releaseExec = CountDownLatch(1)
        val dockerClient = spyk(DockerClientBuilder.getInstance().build())
        every { dockerClient.execCreateCmd(any()) } answers {
            execEntered.countDown()
            releaseExec.await()
            callOriginal()
        }
        val serviceId = "dind-daemon-cancelled-${UUID.randomUUID()}"
        val service = DockerContainerService(dockerClient = dockerClient, containerServiceId = serviceId)

        try {
            val start = async(Dispatchers.Default) { service.createAndStartContainer(DockerRuntimeConfigs.dindConfig) }
            assertTrue(withContext(Dispatchers.IO) { execEntered.await(120, TimeUnit.SECONDS) }, "The daemon start was never reached")
            assertEquals(1, serviceContainers(serviceId).size, "The container should exist while its daemon starts")
            start.cancel()
            releaseExec.countDown()

            assertFailsWith<CancellationException> { start.await() }
            assertEquals(emptyList(), serviceContainers(serviceId), "The container whose daemon start was cancelled was left behind")
        } finally {
            releaseExec.countDown()
            service.removeOwnContainers()
        }
    }

    @Test
    fun `a Docker-in-Docker project container is cloned and logged in after its daemon started, and can run containers inside it`() =
        runTest(timeout = DOCKER_TEST_TIMEOUT) {
            assumeTrue(runCatching { getDockerHubToken() }.isSuccess, "A Docker-in-Docker container needs a Docker Hub token")
            val container = containerService.startContainerWithNewProject(
                dockerConfig = DockerRuntimeConfigs.dindConfig,
                repositoryUrl = DockerRuntimeConfigs.DIND_SAMPLE_REPO,
                commitHash = DockerRuntimeConfigs.DIND_SAMPLE_COMMIT,
            )

            assertEquals(
                listOf(ContainerAction.StartDockerDaemon::class, ContainerAction.Clone::class, ContainerAction.DockerLogin::class),
                container.actions.map { it::class },
            )
            // The inner image is the outer container's own busybox and musl, so no registry is involved.
            val import = container.run("tar -C / -c bin lib | docker import - inner-test")
            assertEquals(CommandResult.ExecutionStatus.Completed, import.status, import.output)
            val inner = container.runScript("docker run --rm inner-test /bin/sh -c 'echo hello-from-inner; exit 3'")
            assertEquals(3, inner.exitCode, inner.output)
            assertContains(inner.output, "hello-from-inner")
        }

    @Test
    fun `run records the command, and runWithoutRecord does not`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(dockerConfig = lightWeightConfig)

        container.run("touch recorded.txt")
        container.runWithoutRecord("cat recorded.txt")

        assertEquals(listOf("touch recorded.txt"), container.actions.map { (it as ContainerAction.Run).command })
    }

    @Test
    fun `a patch that does not apply fails, and is not recorded`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = calculatorContainer()

        assertFailsWith<PatchApplicationException> { container.applyPatch("not a patch\n") }

        assertTrue(container.actions.none { it is ContainerAction.PatchApplication }, "The failed patch was recorded")
    }

    @Test
    fun `a container that is already cloned cannot be cloned again`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = calculatorContainer()

        assertFailsWith<IllegalStateException> { container.cloneProject("/root/calculator", BASE_COMMIT) }

        assertEquals(1, container.actions.count { it is ContainerAction.Clone })
    }

    @Test
    fun `a clone of a commit that does not exist fails, and is not recorded`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val container = containerService.createAndStartContainer(dockerConfig = DockerRuntimeConfigs.calculatorConfig)

        assertFailsWith<FailedToCloneProjectException> { container.cloneProject("/root/calculator", "0".repeat(40)) }

        assertTrue(container.actions.none { it is ContainerAction.Clone }, "The failed clone was recorded")
    }

    private suspend fun startContainer(instanceId: String, dockerfile: String): DockerContainer {
        val build = containerService.buildImage(dockerfile, imageTag(instanceId))
        assertEquals(0, build.exitCode, build.output)
        return containerService.startValidationContainer(imageTag(instanceId))
    }

    private suspend fun baseImage(): String = DockerRuntimeConfigs.lightWeightImage.build().tag

    private fun imageTag(instanceId: String) = "dockerfile-validation-$instanceId:latest"

    private suspend fun calculatorContainer() = containerService.startContainerWithNewProject(
        dockerConfig = DockerRuntimeConfigs.calculatorConfig,
        repositoryUrl = "/root/calculator",
        commitHash = BASE_COMMIT,
    )

    private fun assertContainerRunning(containerToBeRunning: DockerContainer) {
        val containers = dockerClient.listContainersCmd().exec()
        val isRunning = containers.any {
            container -> container.state == "running" && container.id == containerToBeRunning.id
        }
        assertTrue(isRunning, "Container ${containerToBeRunning.id} should be running")
    }

    private fun assertContainerIsRemoved(containerToBeRunning: DockerContainer) {
        val containers = dockerClient.listContainersCmd().exec()
        val exists = containers.any {
                container -> container.id == containerToBeRunning.id
        }
        assertFalse(exists, "Container ${containerToBeRunning.id} should be removed")
    }

    private suspend fun assertAgentFilePreserved(container: DockerContainer) {
        val agentFileResult = container.run("cat agent-generated.txt")
        assertEquals(CommandResult.ExecutionStatus.Completed, agentFileResult.status,
            "Agent-created file outside the patch should not be removed by revertPatchedFiles")
        assertEquals("agent work", agentFileResult.output)
    }

    private fun loadPatch(path: String): String {
        return javaClass.getResource("/patch_diffs/$path")!!.readText()
    }
}
