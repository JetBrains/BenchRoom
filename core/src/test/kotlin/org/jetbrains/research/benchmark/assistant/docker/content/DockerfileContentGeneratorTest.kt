package org.jetbrains.research.benchmark.assistant.docker.content

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgentResult
import org.jetbrains.research.benchmark.assistant.execution.BaseImage
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidationRuntimeReport
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.GitCredentialConfig
import org.jetbrains.research.benchmark.assistant.docker.DockerImage
import org.jetbrains.research.benchmark.assistant.docker.action.ContainerAction
import org.jetbrains.research.benchmark.assistant.docker.action.shellCommands
import org.jetbrains.research.benchmark.assistant.tools.CommandResult
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DockerfileContentGeneratorTest {

    private val healthCheckPath = "/tmp/project-setup-complete"
    private val projectSetupInitiationPath = "/usr/local/bin/project-setup-init.sh"
    private val generator = DockerfileContentGenerator(healthCheckPath, projectSetupInitiationPath)
    private val baseImage = DockerImage.fromTag("test-image:latest")

    @Test
    fun `Dockerfile starts with base image FROM line`() = runTest {
        val result = generate()
        assertTrue(result.startsWith("FROM test-image:latest"), "Expected Dockerfile to start with FROM line, got:\n$result")
    }

    @Test
    fun `Dockerfile contains SHELL instruction`() = runTest {
        val result = generate()
        assertContains(result, """SHELL ["/bin/bash", "-c"]""")
    }

    @Test
    fun `clone commands appear as RUN instructions with mount`() = runTest {
        val result = generate(actions = listOf(ContainerAction.Clone("https://example.com/repo.git", "abc123")))
        assertContains(result, "RUN git init .")
        assertContains(result, "RUN --mount=type=ssh git fetch --depth 1 origin abc123")
    }

    @Test
    fun `a fetch with a git credential mounts its variables as secrets instead of the SSH agent`() = runTest {
        val credential = GitCredentialConfig("example.com", usernameEnv = "GIT_USER", passwordEnv = "GIT_TOKEN")
        val result = generate(actions = listOf(ContainerAction.Checkout("abc123", "https://example.com/repo.git", credential)))

        val fetch = result.lines().single { "fetch" in it }
        assertTrue(
            fetch.startsWith(
                "RUN --mount=type=secret,id=GIT_USER,mode=0444 --mount=type=secret,id=GIT_TOKEN,mode=0444 " +
                    "export GIT_USER=\"\$(cat /run/secrets/GIT_USER 2>/dev/null)\"; " +
                    "export GIT_TOKEN=\"\$(cat /run/secrets/GIT_TOKEN 2>/dev/null)\"; " +
                    "git cat-file -e abc123"
            ),
            fetch,
        )
        assertFalse("--mount=type=ssh" in result, result)
        assertContains(result, "RUN git checkout -f -q --detach abc123 && git clean -fdq")
    }

    @Test
    fun `a checkout without a git credential keeps the SSH agent mount`() = runTest {
        val result = generate(actions = listOf(ContainerAction.Checkout("abc123", "ssh://git@example.com/repo.git")))
        assertTrue(result.lines().single { "fetch" in it }.startsWith("RUN --mount=type=ssh git cat-file -e abc123"), result)
        assertFalse("type=secret" in result, result)
    }

    @Test
    fun `a history with more than one clone is rejected`() = runTest {
        val clone = ContainerAction.Clone("https://example.com/repo.git", "abc123")
        assertFailsWith<IllegalArgumentException> { generate(actions = listOf(clone, clone)) }
    }

    @Test
    fun `Dockerfile contains HEALTHCHECK targeting the configured path`() = runTest {
        val result = generate()
        assertContains(result, "HEALTHCHECK")
        assertContains(result, healthCheckPath)
    }

    @Test
    fun `Dockerfile contains ENTRYPOINT targeting the configured path`() = runTest {
        val result = generate()
        assertContains(result, """ENTRYPOINT ["$projectSetupInitiationPath"]""")
    }

    @Test
    fun `init script heredoc targets and then marks the init script executable`() = runTest {
        val result = generate()
        assertContains(result, "cat <<'SETTINGS' > $projectSetupInitiationPath")
        assertContains(result, "chmod +x $projectSetupInitiationPath")
    }




    @Test
    fun `setup commands are ordered by the order they ran`() = runTest {
        val compile = run("mvn compile")
        val install = run("mvn install")
        // setupCommands lists install first, but actual execution order was compile → install
        val result = generate(
            accepted = acceptedResult(setupCommands = mapOf("" to listOf("mvn install", "mvn compile"))),
            actions = listOf(compile, install),
        )
    	assertTrue(result.contains("mvn compile"))
        assertTrue(result.contains("mvn install"))
        assertTrue(
            result.indexOf("mvn compile") < result.indexOf("mvn install"),
            "Setup commands should follow execution order, not the order in setupCommands map"
        )
    }

    @Test
    fun `post-clone commands appear in init script`() = runTest {
        val postCloneScript = ContainerAction.PostCloneScript("touch ready.txt")
        val result = generate(actions = listOf(postCloneScript))
        postCloneScript.shellCommands().forEach { assertContains(result, it) }
    }

    @Test
    fun `empty command maps produce a valid Dockerfile without errors`() = runTest {
        val result = generate()
        assertTrue(result.isNotBlank())
        assertContains(result, "FROM test-image:latest")
        assertContains(result, "HEALTHCHECK")
        assertContains(result, "ENTRYPOINT")
    }

    // ── generate(initScript: String) overload ─────────────────────────────────

    @Test
    fun `generate with raw initScript embeds the script content in heredoc`() = runTest {
        val result = generateWithScript(initScript = "#!/bin/bash\necho hello")
        assertContains(result, "cat <<'SETTINGS' > $projectSetupInitiationPath")
        assertContains(result, "#!/bin/bash\necho hello")
        assertContains(result, "SETTINGS")
        assertContains(result, "chmod +x $projectSetupInitiationPath")
    }

    @Test
    fun `generate with raw initScript still includes HEALTHCHECK and ENTRYPOINT`() = runTest {
        val result = generateWithScript(initScript = "#!/bin/bash\necho setup")
        assertContains(result, "HEALTHCHECK")
        assertContains(result, healthCheckPath)
        assertContains(result, """ENTRYPOINT ["$projectSetupInitiationPath"]""")
    }

    @Test
    fun `generate with raw initScript includes clone commands as RUN instructions`() = runTest {
        val result = generateWithScript(
            actions = listOf(ContainerAction.Clone("https://example.com/repo.git", "abc123")),
            initScript = "#!/bin/bash",
        )
        assertContains(result, "RUN git remote add origin https://example.com/repo.git")
    }

    // ── init script body ──────────────────────────────────────────────────────

    @Test
    fun `generated init script contains bash shebang and strict mode`() = runTest {
        val result = generate()
        assertContains(result, "#!/bin/bash")
        assertContains(result, "set -ex")
    }

    @Test
    fun `generated init script touches the health check path`() = runTest {
        val result = generate()
        assertContains(result, "touch $healthCheckPath")
    }

    @Test
    fun `generated init script ends with exec forwarding`() = runTest {
        val result = generate()
        assertContains(result, """exec "${'$'}@"""")
    }

    // ── test commands excluded from setup ──────────────────────────────────────

    @Test
    fun `test execution commands are excluded from the setup script body`() = runTest {
        val testCommand = "mvn test -Dtest=FooTest"
        val setupCommand = "mvn install"
        val result = generate(
            accepted = acceptedResult(
                failToPass = listOf(TestSuite(name = "FooTest", executionCommand = testCommand)),
                setupCommands = mapOf("" to listOf(setupCommand, testCommand)),
            ),
            actions = listOf(run(setupCommand), run(testCommand)),
        )
        // setupCommand should appear but testCommand should be excluded from setup section
        assertContains(result, setupCommand)
        // testCommand must NOT appear in the init script (only setupCommand should be in setup body)
        val initScriptStart = result.indexOf("cat <<'SETTINGS'")
        val initScriptEnd = result.indexOf("SETTINGS", initScriptStart + 1)
        val initScriptBody = result.substring(initScriptStart, initScriptEnd)
        assertTrue(
            !initScriptBody.contains(testCommand),
            "Test command should be excluded from setup script body"
        )
    }

    @Test
    fun `test suites with null executionCommand do not contribute to excluded commands`() = runTest {
        val setupCommand = "mvn install"
        val result = generate(
            accepted = acceptedResult(
                failToPass = listOf(TestSuite(name = "FooTest", executionCommand = null)),
                setupCommands = mapOf("" to listOf(setupCommand)),
            ),
            actions = listOf(run(setupCommand)),
        )
        assertContains(result, setupCommand)
    }

    // ── fallback ordering ─────────────────────────────────────────────────────

    @Test
    fun `setup commands with unknown execution order fall back to empty-key first then other keys`() = runTest {
        // None of the setup commands were run, triggering fallback
        val result = generate(
            accepted = acceptedResult(
                setupCommands = mapOf(
                    "" to listOf("echo base-setup"),
                    "extra" to listOf("echo extra-setup"),
                ),
            ),
            actions = emptyList(),
        )
        assertTrue(result.indexOf("echo base-setup") < result.indexOf("echo extra-setup"),
            "Empty-key setup commands should appear before named-key commands in fallback ordering")
    }

    @Test
    fun `init script is written as root and the base image's user is restored`() = runTest {
        val image = DockerImage.fromDockerfileContent("t", "FROM base\nUSER agent\nWORKDIR /workspace")
        val lines = generator.generate(image, emptyList(), "echo hi").dockerFileContent.lines()
        assertTrue(lines.indexOf("USER root") < lines.indexOf("RUN cat <<'SETTINGS' > $projectSetupInitiationPath"))
        assertTrue(lines.indexOf("RUN chmod +x $projectSetupInitiationPath") < lines.lastIndexOf("USER agent"))
        assertTrue(lines.lastIndexOf("USER agent") < lines.indexOf("""ENTRYPOINT ["$projectSetupInitiationPath"]"""))
        assertEquals(lines.lastIndexOf("USER agent") + 1, lines.indexOf("RUN mkdir -p ~/.gradle"), "The user's Gradle home is created as that user")
    }

    @Test
    fun `no USER switch for a root base image`() = runTest {
        assertTrue("USER root" !in generateWithScript().lines())
        assertNull("FROM x\nUSER agent\nUSER root".lastUser())
        assertEquals("agent", "FROM x\nuser agent".lastUser())
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private suspend fun generate(
        accepted: ExecutionValidationAgentResult.Accepted = acceptedResult(),
        actions: List<ContainerAction> = emptyList(),
    ): String = generator.generate(
        ExecutionValidationRuntimeReport(accepted.failToPass, accepted.passToPass, actions, BaseImage.of(baseImage), accepted.setupCommands)
    ).dockerFileContent

    private suspend fun generateWithScript(
        actions: List<ContainerAction> = emptyList(),
        initScript: String = "",
    ): String = generator.generate(
        baseImage = baseImage,
        actions = actions,
        initScript = initScript,
    ).dockerFileContent

    private fun acceptedResult(
        failToPass: List<TestSuite> = emptyList(),
        passToPass: List<TestSuite> = emptyList(),
        setupCommands: Map<String, List<String>> = emptyMap(),
    ) = ExecutionValidationAgentResult.Accepted(failToPass, passToPass, setupCommands)

    private fun run(command: String) = ContainerAction.Run(
        command = command,
        workingDirectory = "/repo",
        result = CommandResult(status = CommandResult.ExecutionStatus.Completed, output = ""),
    )
}
