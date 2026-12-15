package org.jetbrains.research.benchmark.assistant.claudecode

import org.jetbrains.research.benchmark.assistant.util.LiteLLMConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClaudeCodeCommandTest {

    private val liteLLMConfig = LiteLLMConfig(baseUrl = "https://proxy.example/", apiKey = "secret-token")

    @Test
    fun `command carries the quoted prompt and schema and redirects output`() {
        val command = buildClaudeCommand(
            options = ClaudeCodeOptions(liteLLMConfig = liteLLMConfig),
            prompt = "it's a prompt",
            jsonSchema = """{"type":"object"}""",
        )

        assertEquals(
            "claude -p 'it'\"'\"'s a prompt' --output-format json" +
                " --json-schema '{\"type\":\"object\"}'" +
                " --dangerously-skip-permissions > $OUTPUT_FILE",
            command,
        )
    }

    @Test
    fun `free-form flags are forwarded in order and shell-quoted`() {
        val options = ClaudeCodeOptions(
            flags = listOf("--model", "anthropic/claude-sonnet-4-6", "--append-system-prompt", "line one\nit's line two"),
            liteLLMConfig = liteLLMConfig,
        )

        val command = buildClaudeCommand(options, prompt = "p", jsonSchema = "{}")

        assertTrue("'--model' 'anthropic/claude-sonnet-4-6'" in command)
        assertTrue("'--append-system-prompt' 'line one\nit'\"'\"'s line two'" in command)
    }

    @Test
    fun `env combines proxy connection, defaults and free-form overrides`() {
        val options = ClaudeCodeOptions(
            env = mapOf("MAX_THINKING_TOKENS" to "8000", "IS_SANDBOX" to "0"),
            liteLLMConfig = liteLLMConfig,
        )

        val env = buildClaudeEnv(options)

        assertEquals(
            mapOf(
                "ANTHROPIC_BASE_URL" to "https://proxy.example/",
                "ANTHROPIC_AUTH_TOKEN" to "secret-token",
                "IS_SANDBOX" to "0",
                "DISABLE_AUTOUPDATER" to "1",
                "CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC" to "1",
                "MAX_THINKING_TOKENS" to "8000",
            ),
            env,
        )
    }
}
