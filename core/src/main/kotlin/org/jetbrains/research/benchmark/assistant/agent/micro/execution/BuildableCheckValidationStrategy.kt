package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import ai.koog.agents.core.agent.AIAgentFunctionalStrategy
import ai.koog.agents.core.agent.context.AIAgentFunctionalContext
import ai.koog.agents.core.agent.functionalStrategy
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.tools.CommandResult
import org.jetbrains.research.benchmark.assistant.tools.subgraph.CleanBuildFinishTool
import org.jetbrains.research.benchmark.assistant.tools.subgraph.EnvironmentSetupFinishTool
import org.jetbrains.research.benchmark.assistant.util.createFileLogger

internal const val patchIsEmptyComment = "Both code and test patches are empty"
internal const val buildFailedAfterPatchComment = "Build failed after applying the patch"
internal const val cleanFailedComment = "Clean failed after applying the patch"

private val logger =
    LoggerFactory.createFileLogger()

private fun log(message: String) = logger.info { "🤖 BuildableCheck Strategy: $message" }

internal fun buildableCheckValidationStrategy(
    id: String,
    container: DockerContainer,
    taskBuilder: SWETaskBuilder,
    agentExplanation: String?,
    providedSetupCommands: Map<String, List<String>>?,
): AIAgentFunctionalStrategy<String, ExecutionValidationAgentResult> = functionalStrategy(id) { input ->
    llm.writeSession { updatePrompt { user(input) } }

    val codePatch = taskBuilder.codeChange.codePatch ?: ""
    val testPatch = taskBuilder.codeChange.testPatch ?: ""

    if (codePatch.isEmpty() && testPatch.isEmpty()) return@functionalStrategy ExecutionValidationAgentResult.Rejected(RejectionReason.PatchIsEmpty)

    loadProjectSetupCommandsHint(providedSetupCommands)

    // Step 1: Apply patches
    log("Applying patches...")

    // Apply the test patch if provided
    runCatching { container.applyPatch(testPatch, isTest = true) }
        .getOrElse {
            return@functionalStrategy ExecutionValidationAgentResult.Rejected(RejectionReason.TestPatchApplicationFailed(error = it.message ?: ""))
        }

    // Apply the code patch if provided
    runCatching { container.applyPatch(codePatch) }
        .getOrElse {
            return@functionalStrategy ExecutionValidationAgentResult.Rejected(RejectionReason.CodePatchApplicationFailed(error = it.message ?: ""))
        }

    // Step 2: Setup environment and build the project with patches applied
    log("Setting up environment and building with patches applied...")

    val setupResult = runEnvironmentSetupLoop(agentExplanation)
    if (setupResult.isRejected) return@functionalStrategy ExecutionValidationAgentResult.Rejected(RejectionReason.BuildFailedAfterPatch(setupResult.explanation))

    val initCommands = setupResult.initCommands()
    log("Build succeeded with patches. Cleaning...")

    // Step 3: Clean build
    val cleanResult = runCleanLoop(setupResult)
    if (cleanResult.isRejected) {
        return@functionalStrategy ExecutionValidationAgentResult.Rejected(RejectionReason.CleanFailed, setupCommands = initCommands)
    }

    log("Clean succeeded.")

    // Step 4: Rollback to the base branch (state without patches)
    container.getUncommittedChanges().let { logger.debug { "Before reverting. Project uncommitted changes:\n$it" } }
    container.revertFilesToHead(taskBuilder.codeChange.modifiedFiles())
    container.getUncommittedChanges().let { logger.debug { "Reverted code and test patches. Project uncommitted changes:\n$it" } }

    log("Reverted to base branch. Trying to build again...")

    // Step 5: Try to build again using the same set of commands
    val buildWithoutPatch = runBuildAgain(container, setupResult.buildCommands)

    // Convert build commands to TestSuite format for storage
    val buildTestSuites = setupResult.buildCommands.flatMap { (module, commands) ->
        commands.mapIndexed { index, command ->
            val suiteName = if (module.isEmpty()) {
                "root:build_command_$index"
            } else {
                "$module:build_command_$index"
            }
            TestSuite(name = suiteName, executionCommand = command)
        }
    }

    // If build failed without patch, put in failToPass; otherwise in passToPass
    if (!buildWithoutPatch) {
        log("Build failed without patch - tests added to failToPass")
        ExecutionValidationAgentResult.Accepted(
            failToPass = buildTestSuites,
            passToPass = emptyList(),
            setupCommands = initCommands,
        )
    } else {
        log("Build succeeded without patch - tests added to passToPass")
        ExecutionValidationAgentResult.Accepted(
            failToPass = emptyList(),
            passToPass = buildTestSuites,
            setupCommands = initCommands,
        )
    }
}

private suspend fun AIAgentFunctionalContext.runEnvironmentSetupLoop(
    agentExplanation: String?
): EnvironmentSetupFinishTool.Result = runAgenticLoop(
    prompt = generateBuildableCheckPrompt(agentExplanation),
    finishTool = EnvironmentSetupFinishTool,
)

private suspend fun AIAgentFunctionalContext.runCleanLoop(
    setupResult: EnvironmentSetupFinishTool.Result
): CleanBuildFinishTool.Result = runAgenticLoop(
    prompt = generateCleanBuildPrompt(setupResult),
    finishTool = CleanBuildFinishTool,
)


/**
 * Re-runs a set of build commands within a given Docker container, ensuring they complete successfully.
 * If any command fails, logs the failure and returns `false`.
 *
 * @param container The Docker container where the build commands will be executed.
 * @param buildCommands A map of module names to their corresponding lists of build commands.
 *                      If the module name is an empty string, the commands will be run from the default working directory.
 * @return A boolean indicating whether all build commands were executed successfully (`true` if successful, `false` otherwise).
 */
private suspend fun runBuildAgain(
    container: DockerContainer,
    buildCommands: Map<String, List<String>>
): Boolean {
    // Re-run the build commands from setup
    return try {
        for ((module, commands) in buildCommands) {
            for (command in commands) {
                val result = container.run(command, module.ifEmpty { null })
                if (result.status != CommandResult.ExecutionStatus.Completed) {
                    log("Build command failed: $command (status: ${result.status})")
                    return false
                }
            }
        }
        true
    } catch (e: Exception) {
        log("Build failed with exception: ${e.message}")
        false
    }
}