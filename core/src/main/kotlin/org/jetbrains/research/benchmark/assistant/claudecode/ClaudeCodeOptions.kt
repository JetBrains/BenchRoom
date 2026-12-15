package org.jetbrains.research.benchmark.assistant.claudecode

import org.jetbrains.research.benchmark.assistant.util.LiteLLMConfig

data class ClaudeCodeOptions(
    val flags: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val liteLLMConfig: LiteLLMConfig,
)
