package org.jetbrains.research.benchmark.assistant

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import io.ktor.utils.io.CancellationException
import kotlin.uuid.ExperimentalUuidApi

@OptIn(ExperimentalUuidApi::class)
data object CustomEventHandler {
    private val logger = LoggerFactory.create(CustomEventHandler::class)
    private val toolsWithoutArgument = listOf("think", "__ask_user__", "execute_command")
    fun create(): EventHandlerConfig.() -> Unit = {

        onToolCallStarting {
            // 🤔
            if (it.toolName == "think") {
                logger.info { "\uD83E\uDD14 Agent is thinking..." }
            }
            // 🤖🔧
            if (!toolsWithoutArgument.contains(it.toolName)){
                logger.info { "\uD83E\uDD16\uD83D\uDD27 Agent using tool: ${it.toolName}. Args: ${it.toolArgs}" }
            }

            logger.debug { "Tool called: ${it.toolName}" }
            logger.debug { "Args: ${it.toolArgs}" }
        }

        onToolCallCompleted {
            if (it.toolName == "execute_command") {
                logger.debug { "Tool ${it.toolName} resulted with: ${it.toolResult?.toString()?.let(::truncateForLog)}." +
                        " Keep in mind that the agent may see truncated output." }
            } else {
                logger.debug { "Tool ${it.toolName} resulted with: ${it.toolResult}" }
            }

        }

        onToolValidationFailed {
            logger.error { "Tool validation failed: ${it.error}" }
        }

        onToolCallFailed {
            logger.error { "Tool call failed: ${it.error}" }
        }

        onAgentExecutionFailed {
            if (it.throwable !is CancellationException) logger.error { "Agent run error: ${it.throwable}" }
        }

        onAgentCompleted {
            logger.debug { "Agent finished: ${it.agentId}" }
            logger.debug { "Result: ${it.result}" }
        }
    }
}

private const val LOG_HEAD_CHARS = 2_000
private const val LOG_TAIL_CHARS = 6_000

/** The agent sees at most `DockerCommandExecutor.maxLinesToPreserve` lines of a command's output, but one line can be very long. */
internal fun truncateForLog(output: String): String =
    if (output.length <= LOG_HEAD_CHARS + LOG_TAIL_CHARS) output
    else output.take(LOG_HEAD_CHARS) +
        "\n[... ${output.length - LOG_HEAD_CHARS - LOG_TAIL_CHARS} characters omitted ...]\n" +
        output.takeLast(LOG_TAIL_CHARS)
