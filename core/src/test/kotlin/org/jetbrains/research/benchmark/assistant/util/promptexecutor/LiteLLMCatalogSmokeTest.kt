package org.jetbrains.research.benchmark.assistant.util.promptexecutor

import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.model.executeStructured
import ai.koog.prompt.message.Message
import ai.koog.prompt.params.LLMParams
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Tag
import kotlin.test.Test
import kotlin.test.assertTrue

@Tag("external")
@Disabled
class LiteLLMCatalogSmokeTest {

    @Test
    fun `every catalog model responds through the LiteLLM proxy`() = runBlocking {
        val executor = createLiteLLMPromptExecutor()
        val prompt = prompt(id = "litellm-smoke") { user("Reply with the single word: ok") }

        val failures = mutableListOf<String>()
        BenchRoomModels.all.forEach { model ->
            runCatching { executor.execute(prompt, model.llModel, emptyList()) }
                .fold(
                    onSuccess = { responses ->
                        val content = (responses.firstOrNull() as? Message.Assistant)?.content?.take(40)
                        println("PASS ${model.name} -> ${model.liteLLMId}: $content")
                    },
                    onFailure = { e ->
                        println("FAIL ${model.name} -> ${model.liteLLMId}: ${e.message?.take(200)}")
                        failures += model.name
                    },
                )
        }
        println("Cost snapshot: ${executor.cost()}")

        assertTrue(failures.isEmpty(), "Models failing through the LiteLLM proxy: $failures")
    }

    @Test
    fun `every catalog model returns structured output through the LiteLLM proxy`() = runBlocking {
        val executor = createLiteLLMPromptExecutor()
        val prompt = prompt(id = "litellm-structured-smoke") { user("Is everything ok? Report is_ok = true.") }

        val failures = mutableListOf<String>()
        BenchRoomModels.all.forEach { model ->
            runCatching {
                executor.executeStructured(
                    prompt = prompt,
                    model = model.llModel,
                    serializer = SmokeVerdict.serializer(),
                    examples = listOf(SmokeVerdict(isOk = true)),
                ).getOrThrow()
            }.fold(
                onSuccess = { println("PASS ${model.name}: ${it.data}") },
                onFailure = { e -> println("FAIL ${model.name}: ${e.message?.take(200)}"); failures += model.name },
            )
        }

        assertTrue(failures.isEmpty(), "Models failing structured output through the LiteLLM proxy: $failures")
    }

    @Test
    fun `anthropic thinking tuning translates and responds through the LiteLLM proxy`() = runBlocking {
        val executor = createLiteLLMPromptExecutor()
        val tunedPrompt = prompt(
            id = "litellm-thinking-smoke",
            params = LLMParams(
                maxTokens = 64_000,
                additionalProperties = mapOf(
                    "thinking" to buildJsonObject { put("type", JsonPrimitive("adaptive")) },
                    "output_config" to buildJsonObject { put("effort", JsonPrimitive("low")) },
                    "cache_control" to buildJsonObject { put("type", JsonPrimitive("ephemeral")) },
                ),
            ),
        ) { user("Reply with the single word: ok") }

        val responses = executor.execute(tunedPrompt, BenchRoomModels.Sonnet4_6Agentic.llModel, emptyList())

        println("Thinking-tuned response: ${responses.map { (it as? Message.Assistant)?.content?.take(60) }}")
        assertTrue(responses.isNotEmpty())
    }
}

@Serializable
private data class SmokeVerdict(@SerialName("is_ok") val isOk: Boolean)
