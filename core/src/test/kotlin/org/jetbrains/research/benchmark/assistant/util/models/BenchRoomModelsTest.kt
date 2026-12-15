package org.jetbrains.research.benchmark.assistant.util.models

import ai.koog.prompt.llm.LLMCapability
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame

class BenchRoomModelsTest {

    @Test
    fun `llModel carries the generic name and the BenchRoom provider`() {
        val model = BenchRoomModels.GPT5_4.llModel

        assertEquals("gpt-5-4", model.id)
        assertEquals(BenchRoomProvider, model.provider)
    }

    @Test
    fun `byId finds models by their generic name`() {
        assertSame(BenchRoomModels.GPT5_4, BenchRoomModels.byId("gpt-5-4"))
    }

    @Test
    fun `require throws for ids that are not in the catalog`() {
        assertFailsWith<IllegalArgumentException> { BenchRoomModels.require("not-a-benchroom-model") }
    }

    @Test
    fun `remaining catalog models do not declare fallbacks`() {
        BenchRoomModels.all.forEach { model ->
            assertEquals(emptyList(), model.fallbacks, "${model.name} must not declare fallbacks")
        }
    }

    @Test
    fun `no model declares the OpenAI Responses endpoint capability`() {
        // The Responses capability would make the LiteLLM (OpenAI-compatible) client route to the
        // Responses API instead of chat completions, which LiteLLM proxies do not serve.
        BenchRoomModels.all.forEach { model ->
            assertFalse(
                model.capabilities.contains(LLMCapability.OpenAIEndpoint.Responses),
                "Model ${model.name} must not declare the Responses endpoint capability",
            )
        }
    }
}
