package org.jetbrains.research.benchmark.assistant.claudecode

import ai.koog.agents.core.tools.annotations.LLMDescription
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.docker.DockerRuntimeConfigs
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.tools.CommandResult
import org.jetbrains.research.benchmark.assistant.util.LiteLLMConfig
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Tag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@Serializable
private data class SmokeAnswer(
    @property:LLMDescription("Set to true")
    val ok: Boolean,
    @property:LLMDescription("A short greeting")
    val message: String = "",
)

/**
 * Runs one trivial structured Claude Code invocation in a container through the LiteLLM proxy.
 * Requires a docker daemon and LITELLM_API_KEY — run explicitly after removing @Disabled:
 * `./gradlew :core:testAll --tests '*claudecode.ClaudeCodeSmokeTest*'`
 */
@Tag("docker")
@Tag("external")
class ClaudeCodeSmokeTest {

    @Test
    @Disabled("manual: costs tokens and minutes")
    fun `claude code runs headless in a container`() = runBlocking {
        val containerService = DockerContainerService()
        try {
            val container = containerService.createAndStartContainer(DockerRuntimeConfigs.claudeCodeConfig)

            val version = container.run("claude --version")
            assertEquals(
                CommandResult.ExecutionStatus.Completed, version.status,
                "claude CLI should be installed in the image: ${version.output}",
            )

            val answer = withTimeout(5.minutes) {
                container.runClaudeCode<SmokeAnswer>(
                    prompt = "Do not use any tools. Immediately answer with ok=true and message=\"hello\".",
                    options = ClaudeCodeOptions(
                        flags = listOf(
                            "--model", BenchRoomModels.Sonnet4_6Agentic.liteLLMId,
                            "--max-turns", "3",
                        ),
                        liteLLMConfig = LiteLLMConfig.load(),
                    ),
                )
            }
            assertTrue(answer.ok)
        } finally {
            containerService.removeOwnContainers()
        }
    }

    @Test
    fun `unreachable proxy fails fast with a clear error`() = runBlocking {
        val containerService = DockerContainerService()
        try {
            val container = containerService.createAndStartContainer(DockerRuntimeConfigs.claudeCodeConfig)

            val error = assertFailsWith<ClaudeCodeException>("should fail fast, not hang until claude gives up") {
                withTimeout(20.seconds) {
                    container.runClaudeCode<SmokeAnswer>(
                        prompt = "irrelevant",
                        options = ClaudeCodeOptions(
                            liteLLMConfig = LiteLLMConfig(baseUrl = "http://127.0.0.1:9/", apiKey = "dummy"),
                        ),
                    )
                }
            }
            assertTrue("unreachable" in error.message!!, "unexpected message: ${error.message}")
        } finally {
            containerService.removeOwnContainers()
        }
    }
}
