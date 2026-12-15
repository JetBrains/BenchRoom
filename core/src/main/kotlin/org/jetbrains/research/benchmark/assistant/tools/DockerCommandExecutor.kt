package org.jetbrains.research.benchmark.assistant.tools

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.typeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.docker.ContainerSafeGuard
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer

@Serializable
data class CommandResult(
    val status: ExecutionStatus,
    val output: String,
) {
    @Serializable
    sealed class ExecutionStatus {
        @Serializable
        data object Completed : ExecutionStatus()

        @Serializable
        data class Error(val message: String) : ExecutionStatus()

        @Serializable
        data class PermissionDenied(val message: String) : ExecutionStatus()
    }
}

class DockerCommandExecutor(
    private val container: DockerContainer,
    private val maxLinesToPreserve: Int = 100,
    restrictedFiles: Set<String> = setOf(),
): Tool<DockerCommandExecutor.Args, CommandResult>(
    argsType = typeToken<Args>(),
    resultType = typeToken<CommandResult>(),
    name = NAME,
    description = DESCRIPTION,
) {
    @Serializable
    data class Args(
        @param:LLMDescription("The command to execute. IMPORTANT: Include appropriate flags (-y, -f, --no-input, etc.) to prevent interactive prompts from the command itself.")
        val command: String,
        @param:LLMDescription("The working directory where the command will be executed. Should be an absolute path in the system.")
        val workingDirectory: String,
    )

    private val logger = LoggerFactory.create(DockerCommandExecutor::class)
    private val safeGuard = ContainerSafeGuard(container, restrictedFiles)

    // This is kinda messy, but we need a way to access the name of this tool without actually instantiating it.
    companion object {
        const val NAME = "execute_command"
        val DESCRIPTION = """
            Executes a command in the terminal.

            The command will be executed in the specified working directory.
            Returns the command output (both stdout and stderr).

            BE CAUTIOUS:
            * Avoid commands that run indefinitely:
                - They will not return control back to you (the Agent)
                - You won't get the chance to call cmd+C on those
                - Consider running them as background processes
                - Make note of when to shut them down later

            USAGE GUIDELINES:
            1. Command Verification:
               - After each command execution, verify its output to ensure the intended effect was achieved
        """.trimIndent()
    }

    override suspend fun execute(args: Args): CommandResult = withContext(Dispatchers.IO) {
        if (safeGuard.isForbiddenCommand(args.command)) {
            logger.warning { "✋🏻 Agent is not allowed to run this command: ${args.command}" }
            return@withContext CommandResult(
                status = CommandResult.ExecutionStatus.PermissionDenied("Restricted user is not allowed to run this command"),
                output = ""
            )
        }

        safeGuard.refreshBaseline()

        val commandResult = runCatching { container.run(args.command, args.workingDirectory) }
            .getOrElse { e ->
                CommandResult(
                    status = CommandResult.ExecutionStatus.Error(e.message ?: "Unknown error"),
                    output = "Command execution failed: ${e.message ?: "Unknown error"}"
                )
            }

        val guardedResult = safeGuard.checkAndRestore() ?:
        return@withContext CommandResult(
            status = commandResult.status,
            output = truncateOutput(commandResult.output)
        )

        CommandResult(
            status = CommandResult.ExecutionStatus.Error(""),
            output = truncateOutput(commandResult.output + guardedResult)
        )
    }

    /**
     * Truncates the provided output string if it exceeds a certain number of lines. The method preserves
     * the first and last sections of the output, cutting out the middle lines and providing a note about
     * the truncation.
     *
     * @param output The complete output string that may need to be truncated.
     * @return The truncated output string if the number of lines in the original output exceeds the
     *         configured maximum number of lines to preserve; otherwise, the original output string.
     */
    private fun truncateOutput(output: String): String {
        val lines = output.lines()
        return when {
            lines.size <= maxLinesToPreserve -> output
            else -> {
                val firstPart = lines.take(maxLinesToPreserve / 2).joinToString("\n")
                val lastPart = lines.takeLast(maxLinesToPreserve / 2).joinToString("\n")
                """
                |$firstPart
                |
                |=====================================
                |... Output truncated (${lines.size - maxLinesToPreserve} lines hidden) ...
                |=====================================
                |
                |$lastPart
                """.trimMargin()
            }
        }
    }
}
