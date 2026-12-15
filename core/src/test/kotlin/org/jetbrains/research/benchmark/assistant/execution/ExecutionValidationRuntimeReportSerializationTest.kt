package org.jetbrains.research.benchmark.assistant.execution

import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.docker.action.ContainerAction
import org.jetbrains.research.benchmark.assistant.tools.CommandResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ExecutionValidationRuntimeReportSerializationTest {

    private val json = Json { encodeDefaults = true }

    @Test
    fun `every field survives a JSON round trip except command output, including the command times`() {
        val original = report()

        val decoded = json.decodeFromString(ExecutionValidationRuntimeReport.serializer(), json.encodeToString(ExecutionValidationRuntimeReport.serializer(), original))

        val withoutOutputs = original.actions.map { if (it is ContainerAction.Run) it.copy(result = null) else it }
        assertEquals(original.copy(actions = withoutOutputs), decoded)
    }

    @Test
    fun `command output is not written to the JSON`() {
        val encoded = json.encodeToString(ExecutionValidationRuntimeReport.serializer(), report())

        assertFalse(encoded.contains(OUTPUT), "Command output should not be persisted:\n$encoded")
    }

    private fun report() = ExecutionValidationRuntimeReport(
        failToPass = listOf(TestSuite("ProductTest", "mvn test -Dtest=ProductTest", "mvn test-compile")),
        passToPass = listOf(TestSuite("SumTest", "mvn test -Dtest=SumTest")),
        actions = listOf(
            ContainerAction.Clone("https://example.com/repo.git", "abc123"),
            ContainerAction.StartDockerDaemon,
            ContainerAction.DockerLogin(dockerHubUsername = "hub-user"),
            ContainerAction.DockerLogin(dockerHubUsername = null),
            ContainerAction.PostCloneScript("touch ready.txt"),
            ContainerAction.Run("mvn compile", "/root/agent-work", CommandResult(CommandResult.ExecutionStatus.Completed, OUTPUT), startedAtMillis = 1_000, finishedAtMillis = 2_500),
            ContainerAction.PatchApplication("diff --git a/x b/x", isTest = true),
            ContainerAction.RevertFiles(listOf("src/A.kt", "src/New.kt"), trackedFiles = setOf("src/A.kt")),
        ),
        baseImage = BaseImage("calculator-test:latest", "FROM debian:bookworm-slim", isDockerInDocker = false),
        setupCommands = mapOf("" to listOf("mvn compile"), "module" to listOf("mvn install")),
    )

    companion object {
        private const val OUTPUT = "BUILD SUCCESS with a very long test log"
    }
}
