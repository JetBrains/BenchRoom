package org.jetbrains.research.benchmark.assistant.claudecode

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * The JSON envelope printed by `claude -p --output-format json`.
 */
@Serializable
internal data class ClaudeCodeResult(
    val result: String? = null,
    @SerialName("structured_output") val structuredOutput: JsonElement? = null,
    @SerialName("is_error") val isError: Boolean = false,
    val subtype: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("total_cost_usd") val totalCostUsd: Double? = null,
    @SerialName("num_turns") val numTurns: Int? = null,
    val usage: JsonObject? = null,
)

internal class ClaudeCodeException(message: String) : Exception(message)
