package org.jetbrains.research.benchmark.assistant.docker.content.bake

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService.Companion.SSH_AGENT_IN_CONTAINER
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyTaskBuilder
import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner.CommandResult
import org.junit.jupiter.api.Timeout
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * What `ImageBakerTest` cannot produce on demand: a Docker daemon that stops answering, a Docker-in-Docker image,
 * and a path that cannot be removed. Every script succeeds and prints a Gradle home, except a removal that leaves one
 * of the [unremovable] paths.
 */
class PrepareForCommitTest {

    private val scripts = mutableListOf<Pair<String, Map<String, String>>>()

    /** Paths the removal script cannot remove, as it reports them: only a required removal fails on them. */
    private var unremovable = emptySet<String>()
    private val containerService = mockk<DockerContainerService>().also { service ->
        coEvery { service.runScriptInContainer(any(), any(), any(), any()) } coAnswers {
            val env = arg<Map<String, String>>(3)
            scripts += secondArg<String>() to env
            val left = env["PATHS_TO_REMOVE"].orEmpty().lines().filter { it in unremovable }
            if (left.isNotEmpty() && env["REQUIRE_REMOVAL"] == "true") CommandResult(1, "could not remove ${left.joinToString()}")
            else CommandResult(0, "/root/.gradle\n")
        }
        coEvery { service.writeFileInContainer(any(), any(), any()) } returns Unit
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `a file install that never finishes fails the bake instead of blocking it`() = runBlocking {
        coEvery { containerService.writeFileInContainer(any(), any(), any()) } coAnswers { awaitCancellation() }

        val failure = bakeFailureOf { prepareForCommit(bake(installTimeout = 200), task(), setOf(GradleBakeSupport), dockerInDocker = false, HEALTH_CHECK) }

        assertEquals("Installing /root/.gradle/init.d/offline.gradle did not finish within 200ms", failure)
    }

    @Test
    fun `a credential file that survives the scrub fails the bake`() = runBlocking {
        unremovable = setOf("/root/.m2/settings.xml")

        val failure = bakeFailureOf { prepareForCommit(bake(), task(), setOf(GradleBakeSupport), dockerInDocker = false, HEALTH_CHECK) }

        assertEquals("remove-paths failed (exit code 1): could not remove /root/.m2/settings.xml", failure)
    }

    @Test
    fun `the SSH agent's socket, a mount point, does not fail the bake`() = runBlocking {
        unremovable = setOf(SSH_AGENT_IN_CONTAINER)

        assertNull(bakeFailureOf { prepareForCommit(bake(), task(), setOf(GradleBakeSupport), dockerInDocker = false, HEALTH_CHECK) })
    }

    @Test
    fun `the Docker-in-Docker steps run for a Docker-in-Docker image only, whatever its build tools`() = runBlocking {
        for (tools in listOf(setOf(GradleBakeSupport), setOf(MavenBakeSupport))) {
            scripts.clear()
            prepareForCommit(bake(), task(), tools, dockerInDocker = false, HEALTH_CHECK)
            assertFalse(ranDockerSteps(), "Docker steps ran in a plain ${tools.single().name} image")

            scripts.clear()
            prepareForCommit(bake(), task(), tools, dockerInDocker = true, HEALTH_CHECK)
            assertTrue(ranDockerSteps(), "Docker steps did not run in a Docker-in-Docker ${tools.single().name} image")
        }
    }

    private fun ranDockerSteps(): Boolean {
        val dockerScripts = listOf("docker/pull-dockerfile-bases.sh", "docker/save-docker-cache.sh", "docker/log-out-of-registries.sh")
        val ran = dockerScripts.map { path -> scripts.any { it.first == bakeResource(path) } } +
            scripts.any { "docker-compose down" in it.second["STOP_COMMANDS"].orEmpty() } +
            scripts.any { "/var/run/docker.sock" in it.second["PATHS_TO_REMOVE"].orEmpty() }
        check(ran.distinct().size == 1) { "Only some Docker steps ran: $ran" }
        return ran.first()
    }

    private fun bake(installTimeout: Int = 60_000) =
        BakeSteps(mockk(), containerService, home = "/root", workDir = "/root/agent-work", installTimeout = installTimeout.milliseconds)

    private fun task() = dummyTaskBuilder(tests = SWETask.Tests(failToPass = emptyList(), passToPass = emptyList())).build()

    private companion object {
        const val HEALTH_CHECK = "/tmp/project-setup-complete"
    }
}
