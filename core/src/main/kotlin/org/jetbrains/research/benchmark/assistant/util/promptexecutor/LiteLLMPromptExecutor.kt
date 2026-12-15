package org.jetbrains.research.benchmark.assistant.util.promptexecutor

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.http.client.KoogHttpClientException
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.executor.clients.openai.OpenAIChatParams
import ai.koog.prompt.executor.clients.openai.OpenAIClientSettings
import ai.koog.prompt.executor.clients.openai.OpenAILLMClient
import ai.koog.prompt.executor.clients.openai.base.models.ReasoningEffort
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.params.LLMParams
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.prompt.structure.json.generator.BasicJsonSchemaGenerator
import ai.koog.prompt.structure.json.generator.StandardJsonSchemaGenerator
import io.ktor.http.HttpStatusCode
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.util.LiteLLMConfig
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels

class LiteLLMPromptExecutor(
    private val client: LLMClient,
) : CostReportingPromptExecutor() {

    private val logger = LoggerFactory.create(LiteLLMPromptExecutor::class)

    private val tokenUsageByModel = ConcurrentHashMap<String, ModelTokenUsage>()

    override suspend fun cost(): CostSnapshot = CostSnapshot.TokenUsage(tokenUsageByModel.toMap())

    override suspend fun execute(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): List<Message.Response> {
        val liteLLMModel = model.toLiteLLM()
        val responses = rejectingUnusableToken { client.execute(prompt.withPortableParams(liteLLMModel), liteLLMModel, tools) }
        recordTokenUsage(model.id, responses)
        return responses
    }

    private inline fun <T> rejectingUnusableToken(call: () -> T): T = try {
        call()
    } catch (e: Exception) {
        if (e is CancellationException || !e.isUnauthorized()) throw e
        throw CredentialRejectedException("LiteLLM rejected the LiteLLM token (LITELLM_API_KEY): ${e.message}")
    }

    // The OpenAI client wraps the HTTP failure in its own LLMClientException.
    private fun Throwable.isUnauthorized(): Boolean = generateSequence(this) { it.cause }
        .filterIsInstance<KoogHttpClientException>()
        .any { it.statusCode == HttpStatusCode.Unauthorized.value }

    override fun getStandardJsonSchemaGenerator(model: LLModel): StandardJsonSchemaGenerator =
        client.getStandardJsonSchemaGenerator()

    override fun getBasicJsonSchemaGenerator(model: LLModel): BasicJsonSchemaGenerator =
        client.getBasicJsonSchemaGenerator()

    override fun executeStreaming(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): Flow<StreamFrame> {
        throw NotImplementedError("Streaming is not supported")
    }

    override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
        client.moderate(prompt, model.toLiteLLM())

    override fun close() = client.close()

    // The OpenAI client refuses models that do not declare the Completion capability and the
    // chat-completions endpoint (the endpoint LiteLLM proxies serve), so the translated model
    // always carries both.
    private fun LLModel.toLiteLLM(): LLModel = copy(
        id = BenchRoomModels.require(id).liteLLMId,
        capabilities = (capabilities.orEmpty() +
                listOf(LLMCapability.Completion, LLMCapability.OpenAIEndpoint.Completions)).distinct(),
    )

    // The OpenAI protocol path is strict about params:
    // - a temperature the model does not accept is rejected outright rather than ignored;
    // - provider-specific additionalProperties (e.g. Anthropic thinking/cache_control tuning)
    //   are forwarded to the upstream provider, which rejects them as unknown request fields,
    //   so they are translated to their OpenAI-protocol equivalents where one exists;
    // - a schema the model does not support makes the client throw instead of being ignored
    //   (koog's structured-output fallback relies on that leniency after stripping the
    //   Schema capability from the session model).
    private fun Prompt.withPortableParams(model: LLModel): Prompt {
        val supportedSchema = params.schema?.takeIf { model.supports(it.capability) }
        // Models without temperature support reject explicit values.
        val supportedTemperature = params.temperature?.takeIf { model.supports(LLMCapability.Temperature) }
        val additionalProperties = params.additionalProperties
        val portable = supportedSchema == params.schema && supportedTemperature == params.temperature
        if (portable && additionalProperties == null) return this
        if (additionalProperties == null) {
            return copy(params = params.copy(schema = supportedSchema, temperature = supportedTemperature))
        }
        return copy(
            params = translateAdditionalProperties(params, supportedSchema, supportedTemperature, additionalProperties)
        )
    }

    private fun translateAdditionalProperties(
        params: LLMParams,
        supportedSchema: LLMParams.Schema?,
        supportedTemperature: Double?,
        additionalProperties: Map<String, JsonElement>,
    ): OpenAIChatParams {
        val reasoningEffort = reasoningEffortFrom(additionalProperties)
        logger.warning {
            "Translating provider-specific LLM params for the LiteLLM backend: only " +
                    "$TRANSLATED_PROPERTIES are translated (as reasoning effort: $reasoningEffort); " +
                    "other attributes may be lost: ${additionalProperties.keys - TRANSLATED_PROPERTIES}"
        }
        return OpenAIChatParams(
            temperature = supportedTemperature,
            maxTokens = params.maxTokens,
            numberOfChoices = params.numberOfChoices,
            speculation = params.speculation,
            schema = supportedSchema,
            toolChoice = params.toolChoice,
            user = params.user,
            reasoningEffort = reasoningEffort,
        )
    }

    // LiteLLM maps the OpenAI-protocol reasoning_effort back to provider-specific thinking
    // budgets, so Anthropic-style thinking tuning survives as a reasoning effort.
    private fun reasoningEffortFrom(additionalProperties: Map<String, JsonElement>): ReasoningEffort? {
        val effort = (additionalProperties[OUTPUT_CONFIG_PROPERTY] as? JsonObject)
            ?.get("effort")?.let { it as? JsonPrimitive }?.contentOrNull
        return when {
            effort != null -> when (effort.lowercase()) {
                "none" -> ReasoningEffort.NONE
                "minimal" -> ReasoningEffort.MINIMAL
                "low" -> ReasoningEffort.LOW
                "high" -> ReasoningEffort.HIGH
                else -> ReasoningEffort.MEDIUM
            }
            THINKING_PROPERTY in additionalProperties -> ReasoningEffort.MEDIUM
            else -> null
        }
    }

    private fun recordTokenUsage(modelId: String, responses: List<Message.Response>) {
        responses.forEach { response ->
            tokenUsageByModel.merge(
                modelId,
                ModelTokenUsage(
                    calls = 1,
                    inputTokens = response.metaInfo.inputTokensCount?.toLong() ?: 0,
                    outputTokens = response.metaInfo.outputTokensCount?.toLong() ?: 0,
                ),
            ) { total, call ->
                ModelTokenUsage(
                    calls = total.calls + call.calls,
                    inputTokens = total.inputTokens + call.inputTokens,
                    outputTokens = total.outputTokens + call.outputTokens,
                )
            }
        }
    }

    companion object {
        private const val THINKING_PROPERTY = "thinking"
        private const val OUTPUT_CONFIG_PROPERTY = "output_config"
        private val TRANSLATED_PROPERTIES = setOf(THINKING_PROPERTY, OUTPUT_CONFIG_PROPERTY)

        fun create(config: LiteLLMConfig = LiteLLMConfig.load()): LiteLLMPromptExecutor = LiteLLMPromptExecutor(
            OpenAILLMClient(
                apiKey = config.apiKey,
                settings = OpenAIClientSettings(baseUrl = config.baseUrl),
            )
        )
    }
}
