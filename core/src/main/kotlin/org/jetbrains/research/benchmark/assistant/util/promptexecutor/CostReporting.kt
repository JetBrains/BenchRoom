package org.jetbrains.research.benchmark.assistant.util.promptexecutor

interface CostReporting {
    suspend fun cost(): CostSnapshot
}

sealed interface CostSnapshot {
    data class TokenUsage(
        val byModel: Map<String, ModelTokenUsage>,
    ) : CostSnapshot
}

data class ModelTokenUsage(
    val calls: Int,
    val inputTokens: Long,
    val outputTokens: Long,
)
