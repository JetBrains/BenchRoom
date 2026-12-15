package org.jetbrains.research.benchmark.assistant.util.models

import ai.koog.prompt.llm.LLMCapability

object BenchRoomModels {

    private val registry = mutableMapOf<String, BenchRoomModel>()

    // TODO(open-source): choose public model IDs and capabilities for the agent defaults.

    val Opus4_5 = register(
        BenchRoomModel(
            name = "opus-4-5",
            liteLLMId = "anthropic/claude-opus-4-5",
            capabilities = listOf(
                LLMCapability.Temperature,
                LLMCapability.Schema.JSON.Standard,
                LLMCapability.Tools,
                LLMCapability.ToolChoice,
            ),
            contextLength = 200_000,
            maxOutputTokens = 32_000,
        )
    )

    val GPT5_4 = register(
        BenchRoomModel(
            name = "gpt-5-4",
            liteLLMId = "openai/gpt-5.4",
            capabilities = listOf(
                LLMCapability.Temperature,
                LLMCapability.Schema.JSON.Standard,
                LLMCapability.Speculation,
                LLMCapability.Tools,
                LLMCapability.ToolChoice,
            ),
            contextLength = 128_000,
            maxOutputTokens = 16_000,
        )
    )

    val Sonnet4_6 = register(
        BenchRoomModel(
            name = "sonnet-4-6",
            liteLLMId = "anthropic/claude-sonnet-4-6",
            capabilities = listOf(
                LLMCapability.Completion,
                LLMCapability.Schema.JSON.Standard,
            ),
            contextLength = 200_000,
            maxOutputTokens = 4_000,
        )
    )

    val Sonnet4_6Agentic = register(
        BenchRoomModel(
            name = "sonnet-4-6-agentic",
            liteLLMId = "anthropic/claude-sonnet-4-6",
            capabilities = listOf(
                LLMCapability.Tools,
                LLMCapability.ToolChoice,
                LLMCapability.Completion,
            ),
            contextLength = 200_000,
            maxOutputTokens = 64_000,
        )
    )

    val Opus4_8 = frontierModel(name = "opus-4-8", liteLLMId = "anthropic/claude-opus-4-8")

    val GPT5_5 = frontierModel(name = "gpt-5-5", liteLLMId = "openai/gpt-5.5", contextLength = 1_050_000)

    val Opus5_5 = frontierModel(name = "opus-5-5", liteLLMId = "anthropic/claude-opus-5-5")

    val Sonnet5_5 = frontierModel(name = "sonnet-5-5", liteLLMId = "anthropic/claude-sonnet-5-5")

    val GPT5_6 = frontierModel(name = "gpt-5-6", liteLLMId = "openai/gpt-5.6", contextLength = 922_000)

    val all: List<BenchRoomModel> get() = registry.values.toList()

    fun byId(id: String): BenchRoomModel? = registry[id]

    fun require(id: String): BenchRoomModel = requireNotNull(byId(id)) {
        "Unknown BenchRoom model: $id. Only models from the BenchRoomModels catalog can be executed."
    }

    private fun frontierModel(
        name: String,
        liteLLMId: String,
        contextLength: Long = 1_000_000,
    ): BenchRoomModel = register(
        BenchRoomModel(
            name = name,
            liteLLMId = liteLLMId,
            capabilities = listOf(
                LLMCapability.Schema.JSON.Standard,
                LLMCapability.Tools,
                LLMCapability.ToolChoice,
            ),
            contextLength = contextLength,
            maxOutputTokens = 128_000,
        )
    )

    private fun register(model: BenchRoomModel): BenchRoomModel {
        val previous = registry.put(model.name, model)
        require(previous == null) { "Duplicate BenchRoom model name: ${model.name}" }
        return model
    }
}
