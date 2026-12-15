package org.jetbrains.research.benchmark.assistant.util.models

import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel

class BenchRoomModel(
    val name: String,
    val liteLLMId: String,
    val capabilities: List<LLMCapability>,
    val contextLength: Long? = null,
    val maxOutputTokens: Long? = null,
    val fallbacks: List<BenchRoomModel> = emptyList(),
) {
    val llModel: LLModel = LLModel(
        provider = BenchRoomProvider,
        id = name,
        capabilities = capabilities,
        contextLength = contextLength,
        maxOutputTokens = maxOutputTokens,
    )

}

data object BenchRoomProvider : LLMProvider("benchroom", "BenchRoom")
