package org.jetbrains.research.benchmark.assistant.docker.content

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.action.ContainerAction
import org.jetbrains.research.benchmark.assistant.docker.action.shellCommands
import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner.CommandResult
import org.jetbrains.research.benchmark.assistant.util.testoutput.HeuristicTestOutputClassifier
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContainerValidatorStaticCheckTest {

    private val healthCheckPath = "/tmp/project-setup-complete"
    private val projectSetupInitiationPath = "/usr/local/bin/project-setup-init.sh"
    // The static check runs before the image build; a failing build ends validation right after it.
    private val containerServiceWithFailingBuild = mockk<DockerContainerService> {
        coEvery { buildImage(any(), any()) } returns CommandResult(exitCode = 1, output = "build skipped in this test")
    }
    private val validator = ContainerValidator(
        testOutputClassifier = HeuristicTestOutputClassifier(),
        healthCheckPath = healthCheckPath,
    )

    @Test
    fun `staticCheck fails when Dockerfile has no init script heredoc`() = runTest {
        val result = validate(GeneratedDockerfile("FROM test-image:latest\nSHELL [\"/bin/bash\", \"-c\"]", initScript = null, isDockerInDocker = false))
        assertIs<InvalidDockerfile>(result)
        assertTrue(result.logs.any { "Init script not found" in it })
    }

    @Test
    fun `staticCheck fails when init script tail is missing touch healthcheck line`() = runTest {
        val result = validate(dockerfile(scriptContent = "#!/bin/bash\nexec \"\$@\""))
        assertIs<InvalidDockerfile>(result)
        assertTrue(result.logs.any { "tail check failed" in it })
    }

    @Test
    fun `staticCheck fails when init script tail is missing exec forwarding`() = runTest {
        val result = validate(dockerfile(scriptContent = "#!/bin/bash\ntouch $healthCheckPath"))
        assertIs<InvalidDockerfile>(result)
        assertTrue(result.logs.any { "tail check failed" in it })
    }

    @Test
    fun `staticCheck fails when POST_CLONE_SCRIPT command is absent from init script`() = runTest {
        val result = validate(
            generated = dockerfile(),
            actions = listOf(ContainerAction.PostCloneScript("touch missing-setup.txt")),
        )
        assertIs<InvalidDockerfile>(result)
        assertTrue(result.logs.any { "static dockerfile check failed" in it })
        assertTrue(result.logs.any { "missing" in it })
    }

    @Test
    fun `staticCheck passes when init script tail is correct and all POST_CLONE_SCRIPT commands are present`() = runTest {
        val postCloneScript = ContainerAction.PostCloneScript("touch setup.txt")
        val setupCommands = postCloneScript.shellCommands().joinToString("\n")
        val result = validate(
            generated = dockerfile(
                scriptContent = "#!/bin/bash\n$setupCommands\ntouch $healthCheckPath\nexec \"\$@\""
            ),
            actions = listOf(postCloneScript),
        )
        assertStaticCheckPassed(result)
    }

    @Test
    fun `staticCheck passes when there are no POST_CLONE_SCRIPT commands to verify`() = runTest {
        val result = validate(dockerfile())
        assertStaticCheckPassed(result)
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private fun assertStaticCheckPassed(result: ValidatedDockerfile) {
        // Docker may not be available in unit tests; we only verify the static check did not reject the file.
        if (result is InvalidDockerfile) {
            assertFalse(result.logs.any { "static dockerfile check failed" in it },
                "Static check should have passed but logs show: ${result.logs}")
        }
    }

    private suspend fun validate(
        generated: GeneratedDockerfile,
        actions: List<ContainerAction> = emptyList(),
    ): ValidatedDockerfile = validator.validate(
        tests = SWETask.Tests(failToPass = emptyList(), passToPass = emptyList()),
        actions = actions,
        containerService = containerServiceWithFailingBuild,
        generated = generated,
        instanceId = "test-static-check",
    )

    private fun dockerfile(
        scriptContent: String = "#!/bin/bash\ntouch $healthCheckPath\nexec \"\$@\"",
    ): GeneratedDockerfile {
        val content = listOf(
            "FROM test-image:latest",
            """SHELL ["/bin/bash", "-c"]""",
            "RUN cat <<'SETTINGS' > $projectSetupInitiationPath",
            scriptContent,
            "SETTINGS",
            "RUN chmod +x $projectSetupInitiationPath",
            """HEALTHCHECK --interval=10s CMD test -f "$healthCheckPath" || exit 1""",
            """ENTRYPOINT ["$projectSetupInitiationPath"]""",
        ).joinToString("\n")
        return GeneratedDockerfile(content, scriptContent, isDockerInDocker = false)
    }
}
