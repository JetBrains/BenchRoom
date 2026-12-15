package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.agent.AIAgentFunctionalStrategy
import ai.koog.agents.core.agent.FunctionalAIAgent
import ai.koog.agents.core.agent.config.AIAgentConfig
import ai.koog.agents.core.agent.context.AIAgentFunctionalContext
import ai.koog.agents.core.agent.functionalStrategy
import ai.koog.agents.core.environment.ReceivedToolResult
import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.features.eventHandler.feature.EventHandler
import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.executor.model.StructureFixingParser
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.structure.StructuredResponse
import ai.koog.prompt.text.text
import io.ktor.utils.io.CancellationException
import kotlin.uuid.ExperimentalUuidApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.util.createFileLogger
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels

val executionUtilsLogger = LoggerFactory.createFileLogger()

@OptIn(ExperimentalUuidApi::class)
suspend fun <Output> runFunctionalAgent(
    handler: EventHandlerConfig.() -> Unit,
    executor: PromptExecutor,
    agentName: String,
    tools: ToolRegistry,
    prompt: Prompt,
    strategy: AIAgentFunctionalStrategy<String, Output>,
    model: LLModel = BenchRoomModels.Sonnet4_5.llModel,
    maxAgentIterations: Int = 500,
    agentInput: String,
): Output {
    val runner = FunctionalAIAgent(
        promptExecutor = executor,
        toolRegistry = tools,
        strategy = strategy,
        agentConfig = AIAgentConfig(
            prompt = prompt,
            maxAgentIterations = maxAgentIterations,
            model = model,
        ),
        id = agentName,
    ) {
        install(EventHandler) {
            handler()
        }
    }
    return runner.run(agentInput)!!
}

/**
 * A functional strategy implementation for zero-shot structured request processing.
 * This method attempts to process a structured response based on the given input, using retries
 * and a structure fixing parser. If the response is not parsable, it will generate an error message
 * and attempt the request again.
 *
 * @param maxRetries The maximum number of retry attempts when processing a request. Must be at least 1.
 * @param maxFixingAttempts The maximum number of fixing attempts to parse a response using the fixing model.
 * @param examples An optional list of example outputs to guide the response generation process.
 * @param fixingModel The language model used by the structure fixing parser to handle and correct unparsable responses.
 * @return A functional strategy that processes the input and returns a structured response result.
 */
@Suppress("UNUSED_VARIABLE")
inline fun <reified Output> zeroShotStructuredStrategy(
    maxRetries: Int,
    maxFixingAttempts: Int,
    examples: List<Output> = emptyList(),
    fixingModel: LLModel,
) = functionalStrategy<String, Result<StructuredResponse<Output>>>("zero_shot_structured_strategy") { input ->

    var result: Result<StructuredResponse<Output>>? = null
    var newMessage: String = input
    val fixingParser = StructureFixingParser(
        model = fixingModel,
        retries = maxFixingAttempts,
    )

    for (attemptCount in 1..maxRetries.coerceAtLeast(1)) {
        result = try {
            requestLLMStructured(newMessage, examples, fixingParser)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (e is CredentialRejectedException) throw e
            // This is a workaround for an internal koog bug.
            // If the model's built-in structured output capabilities don't work,
            // we switch to explicitly prompting the model to output the schema.
            // Koog does that internally if the model doesn't have the Schema capability.
            llm.writeSession {
                model = model.copy(
                    capabilities = model.capabilities?.filterNot { it is LLMCapability.Schema }
                )
            }
            executionUtilsLogger.debug {
                "Failed to use the native structured output capabilities of the model. Falling back to explicit prompting:\n$e"
            }
            requestLLMStructured(newMessage, examples, fixingParser)
        }

        if (result.isSuccess) {
            break
        } else {
            val exception = result.exceptionOrNull()!!
            newMessage = text {
                text("Your response is not parsable due to the following error: ")
                text("${exception.message}. ")
                text("Provide a parsable response")
            }
        }
    }

    result!!
}

/**
 * Executes a structured zero-shot agent with the specified configuration, utilizing appropriate strategies and models
 * based on the type of language model provided. This function dynamically dispatches the execution to either
 * `runStructuredZeroShotAgentAnthropic` or `runStructuredZeroShotAgentOpenAI` depending on the model type.
 *
 * @param handler A lambda function to configure event handling during execution.
 * @param executor The prompt executor responsible for managing agent interactions with the language model.
 * @param agentName The unique name identifying the agent instance being executed.
 * @param prompt The primary prompt defining the task or context for the agent.
 * @param model The language model used by the agent for execution. Defaults to `BenchRoomModels.GPT5.llModel`.
 * @param fixingModel The language model used for fixing or refining the output structure if necessary. Defaults to `BenchRoomModels.GPT4_1Mini.llModel`.
 * @param examples A list of example outputs provided to guide the agent's structured output generation. Defaults to an empty list.
 * @param maxRetries The maximum number of retry attempts allowed in case of execution failure. Defaults to 3.
 * @param maxFixingAttempts The maximum number of attempts for fixing the output structure using the fixing model. Defaults to 1.
 * @param agentInput The raw input string provided for processing by the agent.
 * @return The generated output of type `Output`, or null if all retries fail.
 * @throws IllegalArgumentException if the provided model type is not supported.
 */
suspend inline fun <reified Output> runStructuredZeroShotAgent(
    crossinline handler: EventHandlerConfig.() -> Unit,
    executor: PromptExecutor,
    agentName: String,
    prompt: Prompt,
    model: LLModel = BenchRoomModels.GPT5.llModel,
    fixingModel: LLModel = BenchRoomModels.GPT4_1Mini.llModel,
    examples: List<Output> = emptyList(),
    maxRetries: Int = 3,
    maxFixingAttempts: Int = 1,
    agentInput: String,
): Output? {
    val runner = AIAgent(
        id = agentName,
        promptExecutor = executor,
        toolRegistry = ToolRegistry.EMPTY,
        strategy = zeroShotStructuredStrategy<Output>(
            maxRetries, maxFixingAttempts, examples, fixingModel
        ),
        agentConfig = AIAgentConfig(
            prompt = prompt,
            // max iterations can be controlled by maxRetries and maxFixingAttempts args
            // specifying a big number here because it's still required to pass this arg
            maxAgentIterations = 500,
            model = model,
        ),
    ) {
        install(EventHandler) {
            handler()
        }
    }
    return runner.run(agentInput).getOrNull()?.data
}

private const val projectSetupCommandsHintHeader =
    "The following setup commands were previously used for this project but for another version. NOTE: dont apply them before validate that applying these commands makes sense! this version might be different from what you remember:"

internal suspend fun AIAgentFunctionalContext.loadProjectSetupCommandsHint(providedSetupCommands: Map<String, List<String>>?) {
    if (providedSetupCommands == null) return
    val commandsText = buildString {
        appendLine(projectSetupCommandsHintHeader)
        for ((module, commands) in providedSetupCommands) {
            val header = if (module.isEmpty()) rootLevelSetupCommandsHeader else moduleSetupCommandsHeader(module)
            appendLine(header)
            commands.forEach { appendLine("- $it") }
        }
    }.trimEnd()
    llm.writeSession {
        appendPrompt {
            user(commandsText)
        }
    }
}

internal suspend fun AIAgentFunctionalContext.unloadProjectSetupCommandsHint() {
    llm.writeSession {
        rewritePrompt { currentPrompt ->
            Prompt(
                currentPrompt.messages.filter { message ->
                    !message.content.startsWith(projectSetupCommandsHintHeader)
                },
                currentPrompt.id,
                currentPrompt.params
            )
        }
    }
}

/**
 * Runs an agentic loop that repeatedly requests the LLM to call tools until a finish tool is invoked.
 *
 * On each iteration, the LLM response is checked for a call to [finishTool]. When found, the finish
 * tool call is removed from the prompt history (to avoid server errors on subsequent loops) and its
 * arguments are decoded into [T] using [decodeResult]. Otherwise, all returned tool calls are executed
 * and their results are fed back to the LLM for the next iteration.
 *
 * @param T The type to decode the finish tool's arguments into.
 * @param prompt The initial user prompt that starts the loop.
 * @param finishTool The name of the tool whose invocation signals the end of the loop.
 * @param decodeResult A function to decode the finish tool's JSON arguments into [T]. Defaults to
 *   deserializing via [Json.decodeFromJsonElement].
 * @return The decoded result from the finish tool call.
 */
internal suspend inline fun <reified T> AIAgentFunctionalContext.runAgenticLoop(
    prompt: String,
    finishTool: Tool<*, *>,
    noinline decodeResult: (JsonObject) -> T = { Json.decodeFromJsonElement(it) },
): T {
    // Append finish tool to tools if it's not present yet
    llm.writeSession {
        if (finishTool.descriptor !in tools) {
            this.tools += finishTool.descriptor
        }
    }
    var response = requestLLMOnlyCallingTools(prompt)
    while (true) {
        val toolCalls = extractToolCalls(listOf(response))
        // Avoid a provider error if there is already a finish tool call in the prompt when it runs again.
        val finishCall = toolCalls.find { it.tool == finishTool.descriptor.name }
        if (finishCall != null) {
            removeLastToolCallFromHistory()
            return decodeResult(Json.parseToJsonElement(finishCall.content).jsonObject)
        }
        val results = executeMultipleTools(toolCalls)
        response = sendToolResultsOnlyCallingTools(results)
    }
}

internal suspend fun AIAgentFunctionalContext.sendToolResultsOnlyCallingTools(
    results: List<ReceivedToolResult>
): Message.Response {
    return llm.writeSession {
        appendPrompt {
            tool { results.forEach { result(it.toMessage()) } }
        }
        requestLLMOnlyCallingTools()
    }
}

internal suspend fun AIAgentFunctionalContext.removeLastToolCallFromHistory() {
    llm.writeSession {
        val lastMessage = prompt.messages.last()
        if (lastMessage is Message.Tool.Call) {
            rewritePrompt { currentPrompt ->
                Prompt(currentPrompt.messages.dropLast(1), currentPrompt.id, currentPrompt.params)
            }
        }
    }
}

/** What the agent found in its container. [setupCommands] are kept for the repository even when the task is rejected. */
sealed class ExecutionValidationAgentResult(
    open val setupCommands: Map<String, List<String>>?
) {
    data class Accepted(
        val failToPass: List<TestSuite>,
        val passToPass: List<TestSuite>,
        override val setupCommands: Map<String, List<String>>,
    ) : ExecutionValidationAgentResult(setupCommands) {
        override fun toString(): String = "accepted"
    }

    data class Rejected(
        val reason: RejectionReason,
        override val setupCommands: Map<String, List<String>>? = null,
    ) : ExecutionValidationAgentResult(setupCommands) {
        override fun toString(): String = reason.toString()
    }
}
