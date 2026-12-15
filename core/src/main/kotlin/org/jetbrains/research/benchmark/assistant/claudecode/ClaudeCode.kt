package org.jetbrains.research.benchmark.assistant.claudecode

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.shQuote
import org.jetbrains.research.benchmark.assistant.tools.CommandResult

/**
 * Runs headless Claude Code (`claude -p`) inside the container, connected to LiteLLM, and returns
 * the schema-enforced structured result decoded as [T].
 */
suspend inline fun <reified T> DockerContainer.runClaudeCode(
    prompt: String,
    options: ClaudeCodeOptions,
    workingDirectory: String? = null,
): T = runClaudeCode(prompt, options, serializer<T>(), workingDirectory)

// The inline wrapper above exists only to resolve serializer<T>() — that needs a reified type
// param, which only inline functions can have. The work happens here, non-inline, so the file's
// helpers can stay private; @PublishedApi makes this callable from the wrapper's inlined body,
// which is compiled into callers' modules where plain internal declarations are not visible.
// If the work happened in the inline function instead, everything it touches — all helpers
// and constants — would have to become public.
@PublishedApi
internal suspend fun <T> DockerContainer.runClaudeCode(
    prompt: String,
    options: ClaudeCodeOptions,
    deserializer: KSerializer<T>,
    workingDirectory: String?,
): T {
    ensureProxyReachable(options.liteLLMConfig.baseUrl)

    val command = buildClaudeCommand(options, prompt, claudeJsonSchemaFor(deserializer).toString())
    val env = buildClaudeEnv(options).map { (key, value) -> "$key=$value" }
    val execution = run(command, workingDirectory, env = env)
    if (execution.status != CommandResult.ExecutionStatus.Completed) {
        throw ClaudeCodeException("Claude Code exited with an error: ${execution.output.takeLast(MAX_ERROR_OUTPUT_CHARS)}")
    }

    val result = readResult().validated()
    return claudeJson.decodeFromJsonElement(deserializer, result.structuredOutput!!)
}

// Without this check, an unreachable proxy makes claude hang for minutes and fail
// without any useful output.
private suspend fun DockerContainer.ensureProxyReachable(baseUrl: String) {
    val probe = runWithoutRecord("curl -sS -o /dev/null --max-time $PROXY_PROBE_TIMEOUT_SECONDS ${shQuote(baseUrl)}", silent = true)
    if (probe.status != CommandResult.ExecutionStatus.Completed) {
        throw ClaudeCodeException(
            "LiteLLM proxy unreachable from the container at $baseUrl: ${probe.output.takeLast(MAX_ERROR_OUTPUT_CHARS)}"
        )
    }
}

private suspend fun DockerContainer.readResult(): ClaudeCodeResult {
    val raw = runWithoutRecord("cat $OUTPUT_FILE", silent = true)
    if (raw.status != CommandResult.ExecutionStatus.Completed) {
        throw ClaudeCodeException("Claude Code produced no output file: ${raw.output.takeLast(MAX_ERROR_OUTPUT_CHARS)}")
    }
    return runCatching { claudeJson.decodeFromString<ClaudeCodeResult>(raw.output) }
        .getOrElse { throw ClaudeCodeException("Could not parse Claude Code output: ${raw.output.takeLast(MAX_ERROR_OUTPUT_CHARS)}") }
}

private fun ClaudeCodeResult.validated(): ClaudeCodeResult {
    val failure = when {
        isError -> "reported an error"
        subtype != SUCCESS_SUBTYPE -> "finished with subtype '$subtype'"
        structuredOutput == null -> "returned no structured output"
        else -> return this
    }
    throw ClaudeCodeException("Claude Code $failure: $result")
}

internal fun buildClaudeCommand(options: ClaudeCodeOptions, prompt: String, jsonSchema: String): String = buildString {
    append("claude -p ${shQuote(prompt)} --output-format json")
    append(" --json-schema ${shQuote(jsonSchema)}")
    append(" --dangerously-skip-permissions")
    options.flags.forEach { flag -> append(" ").append(shQuote(flag)) }
    append(" > $OUTPUT_FILE")
}

internal fun buildClaudeEnv(options: ClaudeCodeOptions): Map<String, String> {
    val defaults = mapOf(
        "ANTHROPIC_BASE_URL" to options.liteLLMConfig.baseUrl,
        "ANTHROPIC_AUTH_TOKEN" to options.liteLLMConfig.apiKey,
        "IS_SANDBOX" to "1",
        "DISABLE_AUTOUPDATER" to "1",
        "CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC" to "1",
    )
    return defaults + options.env
}

private val claudeJson = Json { ignoreUnknownKeys = true }

private const val SUCCESS_SUBTYPE = "success"
private const val MAX_ERROR_OUTPUT_CHARS = 2000
private const val PROXY_PROBE_TIMEOUT_SECONDS = 10

internal const val OUTPUT_FILE = "/tmp/claude-out.json"
