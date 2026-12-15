package org.jetbrains.research.benchmark.assistant.util.promptexecutor

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.executor.clients.openai.OpenAIChatParams
import ai.koog.prompt.executor.clients.openai.base.models.ReasoningEffort
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.params.LLMParams
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModel
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels

class LiteLLMPromptExecutorTest {

    private val temperatureCapableModel: BenchRoomModel = BenchRoomModels.GPT5_4

    @Test
    fun `execute translates the generic model to its liteLLM id`() = runTest {
        val client = RecordingClient()
        val executor = LiteLLMPromptExecutor(client)

        executor.execute(emptyPrompt(), temperatureCapableModel.llModel, emptyList())

        assertEquals(temperatureCapableModel.liteLLMId, client.executedModels.single().id)
        assertTrue(client.executedModels.single().supports(LLMCapability.OpenAIEndpoint.Completions))
    }

    @Test
    fun `execute rejects models that are not in the catalog`() = runTest {
        val executor = LiteLLMPromptExecutor(RecordingClient())
        val unknownModel = LLModel(provider = LLMProvider.OpenAI, id = "not-in-catalog", capabilities = emptyList())

        assertFailsWith<IllegalArgumentException> {
            executor.execute(emptyPrompt(), unknownModel, emptyList())
        }
    }

    @Test
    fun `execute drops the prompt schema when the model does not declare schema support`() = runTest {
        val client = RecordingClient()
        val executor = LiteLLMPromptExecutor(client)
        val schemaPrompt = prompt(id = "test", params = LLMParams(schema = testSchema())) {}
        val modelWithoutSchemaSupport = gpt4o.llModel.copy(capabilities = emptyList())

        executor.execute(schemaPrompt, modelWithoutSchemaSupport, emptyList())

        assertNull(client.executedPrompts.single().params.schema)
    }

    @Test
    fun `execute keeps the prompt schema when the model declares schema support`() = runTest {
        val client = RecordingClient()
        val executor = LiteLLMPromptExecutor(client)
        val schema = testSchema()
        val schemaPrompt = prompt(id = "test", params = LLMParams(schema = schema)) {}

        executor.execute(schemaPrompt, temperatureCapableModel.llModel, emptyList())

        assertEquals(schema, client.executedPrompts.single().params.schema)
    }

    @Test
    fun `execute drops the temperature when the model does not declare temperature support`() = runTest {
        val client = RecordingClient()
        val executor = LiteLLMPromptExecutor(client)
        val coldPrompt = prompt(id = "test", params = LLMParams(temperature = 0.0)) {}

        executor.execute(coldPrompt, BenchRoomModels.Sonnet4_6.llModel, emptyList())

        assertNull(client.executedPrompts.single().params.temperature)
    }

    @Test
    fun `execute keeps the temperature when the model declares temperature support`() = runTest {
        val client = RecordingClient()
        val executor = LiteLLMPromptExecutor(client)
        val coldPrompt = prompt(id = "test", params = LLMParams(temperature = 0.0)) {}

        executor.execute(coldPrompt, temperatureCapableModel.llModel, emptyList())

        assertEquals(0.0, client.executedPrompts.single().params.temperature)
    }

    @Test
    fun `execute drops the temperature of a translated prompt too`() = runTest {
        val client = RecordingClient()
        val executor = LiteLLMPromptExecutor(client)
        val tunedColdPrompt = prompt(
            id = "test",
            params = LLMParams(
                temperature = 0.0,
                additionalProperties = mapOf("thinking" to buildJsonObject { put("type", JsonPrimitive("adaptive")) }),
            ),
        ) {}

        executor.execute(tunedColdPrompt, BenchRoomModels.Sonnet4_6.llModel, emptyList())

        assertNull(assertIs<OpenAIChatParams>(client.executedPrompts.single().params).temperature)
    }

    @Test
    fun `execute translates anthropic thinking tuning to a reasoning effort and keeps base params`() = runTest {
        val client = RecordingClient()
        val executor = LiteLLMPromptExecutor(client)
        val tunedPrompt = prompt(
            id = "test",
            params = LLMParams(
                maxTokens = 64_000,
                additionalProperties = mapOf(
                    "thinking" to buildJsonObject { put("type", JsonPrimitive("adaptive")) },
                    "output_config" to buildJsonObject { put("effort", JsonPrimitive("low")) },
                    "cache_control" to buildJsonObject { put("type", JsonPrimitive("ephemeral")) },
                ),
            ),
        ) {}

        executor.execute(tunedPrompt, temperatureCapableModel.llModel, emptyList())

        val sentParams = assertIs<OpenAIChatParams>(client.executedPrompts.single().params)
        assertEquals(ReasoningEffort.LOW, sentParams.reasoningEffort)
        assertEquals(64_000, sentParams.maxTokens)
        assertNull(sentParams.additionalProperties)
    }

    private fun testSchema() = LLMParams.Schema.JSON.Standard(
        name = "TestSchema",
        schema = buildJsonObject { put("type", JsonPrimitive("object")) },
    )

    @Test
    fun `cost accumulates the token usage of executed calls per generic model id`() = runTest {
        val client = RecordingClient(inputTokens = 100, outputTokens = 20)
        val executor = LiteLLMPromptExecutor(client)

        executor.execute(emptyPrompt(), temperatureCapableModel.llModel, emptyList())
        executor.execute(emptyPrompt(), temperatureCapableModel.llModel, emptyList())

        val cost = executor.cost() as CostSnapshot.TokenUsage
        assertEquals(
            ModelTokenUsage(calls = 2, inputTokens = 200, outputTokens = 40),
            cost.byModel[temperatureCapableModel.name],
        )
    }

    @Test
    fun `cost counts calls whose responses carry no token counts`() = runTest {
        val client = RecordingClient(inputTokens = null, outputTokens = null)
        val executor = LiteLLMPromptExecutor(client)

        executor.execute(emptyPrompt(), temperatureCapableModel.llModel, emptyList())

        val cost = executor.cost() as CostSnapshot.TokenUsage
        assertEquals(
            ModelTokenUsage(calls = 1, inputTokens = 0, outputTokens = 0),
            cost.byModel[temperatureCapableModel.name],
        )
    }

    private fun emptyPrompt(): Prompt = prompt(id = "test") {}

    private class RecordingClient(
        private val inputTokens: Int? = null,
        private val outputTokens: Int? = null,
    ) : LLMClient() {
        val executedModels = mutableListOf<LLModel>()
        val executedPrompts = mutableListOf<Prompt>()

        override suspend fun execute(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>,
        ): List<Message.Response> {
            executedModels.add(model)
            executedPrompts.add(prompt)
            return listOf(
                Message.Assistant(
                    content = "ok",
                    metaInfo = ResponseMetaInfo.create(
                        clock = Clock.System,
                        inputTokensCount = inputTokens,
                        outputTokensCount = outputTokens,
                    ),
                )
            )
        }

        override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
            throw UnsupportedOperationException("moderation not used in this test")

        override fun llmProvider(): LLMProvider = LLMProvider.OpenAI

        override fun close() {}
    }
}
