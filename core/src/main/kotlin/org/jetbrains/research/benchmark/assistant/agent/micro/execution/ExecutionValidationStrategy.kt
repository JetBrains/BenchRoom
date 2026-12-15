package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import ai.koog.agents.core.agent.AIAgentFunctionalStrategy
import ai.koog.agents.core.agent.context.AIAgentFunctionalContext
import ai.koog.agents.core.agent.functionalStrategy
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.agent.micro.TestSuitePathExtractor
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.action.ContainerAction
import org.jetbrains.research.benchmark.assistant.docker.action.shellCommands
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.tools.CommandResult
import org.jetbrains.research.benchmark.assistant.tools.subgraph.CompileTestFinishTool
import org.jetbrains.research.benchmark.assistant.tools.subgraph.EnvironmentSetupFinishTool
import org.jetbrains.research.benchmark.assistant.util.ProjectLanguageDetector
import org.jetbrains.research.benchmark.assistant.util.createFileLogger
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestCase
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutput
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutputClassifier

internal const val projectSetupFailedComment = "Failed during project setup"
internal const val rootLevelSetupCommandsHeader = "Root-level setup commands:"
internal fun moduleSetupCommandsHeader(module: String) = "For module '$module':"
internal const val testsFailedToCompileComment = "Tests failed to compile/run without the code patch"
internal const val allTestsPassingWithoutCodePatchComment = "All tests are passing before the code patch application"
internal const val testPatchIncludesNoTestsComment = "The patch does not include any changed tests"
internal const val noFailToPassTestsComment = "There are no fail-to-pass tests"
internal const val testsFailingAfterCodePatchComment = "Some tests are not passing after both patches are applied"
internal const val testPatchApplicationFailedComment = "Test Patch application failed"
internal const val codePatchApplicationFailedComment = "Code Patch application failed"
internal const val testPatchAfterRevertApplicationFailedComment = "Test Patch application failed after revert"
internal const val noTestsFoundComment = "No executable tests found by the agent"

private val json = Json { prettyPrint = true }
private val logger = LoggerFactory.createFileLogger()

private fun log(message: String) = logger.info { "\uD83E\uDD16 Strategy: $message" } //🤖

internal fun executionValidationStrategy(
    id: String,
    testSuitePathExtractor: TestSuitePathExtractor,
    projectLanguageDetector: ProjectLanguageDetector,
    testOutputClassifier: TestOutputClassifier,
    container: DockerContainer,
    taskBuilder: SWETaskBuilder,
    agentExplanation: String?,
    providedSetupCommands: Map<String, List<String>>?,
    testMethodSplitting: TestMethodSplitting = NoTestMethodSplitting,
): AIAgentFunctionalStrategy<String, ExecutionValidationAgentResult> = functionalStrategy(id) { input ->
    llm.writeSession { updatePrompt { user(input) } }

    val testPatch = taskBuilder.codeChange.testPatch!!
    val codePatch = taskBuilder.codeChange.codePatch!!

    val testSuitePaths = testSuitePathExtractor.extractTestSuitePaths(testPatch)
    if (testSuitePaths.isEmpty()) return@functionalStrategy ExecutionValidationAgentResult.Rejected(RejectionReason.TestPatchHasNoTests)

    runCatching { container.applyPatch(testPatch, isTest = true) }
        .getOrElse { return@functionalStrategy ExecutionValidationAgentResult.Rejected(RejectionReason.TestPatchApplicationFailed(error = it.message ?: "")) }
    runCatching { container.applyPatch(codePatch) }
        .getOrElse { return@functionalStrategy ExecutionValidationAgentResult.Rejected(RejectionReason.CodePatchApplicationFailed(error = it.message ?: "")) }

    loadProjectSetupCommandsHint(providedSetupCommands)

    log("Setting up environment...")

    val setupResult = runEnvironmentSetupLoop(agentExplanation, testSuitePaths)
    if (setupResult.isRejected) return@functionalStrategy ExecutionValidationAgentResult.Rejected(RejectionReason.ProjectSetupFailed(setupResult.explanation))

    log("Environment set up. Verifying test outputs...")

    val testsWithBothPatches = classifyTestResults(setupResult.testResults, container, testOutputClassifier, testMethodSplitting)
    if (testsWithBothPatches.isEmpty()) return@functionalStrategy ExecutionValidationAgentResult.Rejected(RejectionReason.NoTestsFound)
    if (!testsWithBothPatches.anyPassing())
        return@functionalStrategy ExecutionValidationAgentResult.Rejected(RejectionReason.TestsFailingAfterCodePatch(failingTests = testsWithBothPatches.failingTestCommands()))

    log("Test outputs verified!")

    log("Detecting compilation commands...")
    // While everything is compiling, ask the agent to determine the compilation commands.
    // This approach avoids the agent running in a loop to fix compilation errors later, when it might not be compiling.
    unloadProjectSetupCommandsHint()
    val testCompilationCommands = determineTestCompilationCommands(testSuitePaths, container, projectLanguageDetector, agentExplanation)

    val patchedFiles = taskBuilder.codeChange.modifiedFiles()

    log("Reverting code changes...")
    container.getUncommittedChanges().let { logger.debug { "Before reverting. Project uncommitted changes:\n$it" } }
    container.revertFilesToHead(patchedFiles)
    container.getUncommittedChanges().let { logger.debug { "Reverted code and test patches. Project uncommitted changes:\n$it" } }

    val initCommands = setupResult.initCommands()

    runCatching { container.applyPatch(testPatch, isTest = true) }
        .getOrElse {
            return@functionalStrategy ExecutionValidationAgentResult.Rejected(RejectionReason.TestPatchApplicationFailedAfterRevert(error = it.message ?: ""), setupCommands = initCommands)
        }

    container.replayProjectSetup(
        setupCommands = initCommands,
        testCommands = testsWithBothPatches.map { it.command },
    )

    // The compilation commands run before the reruns. Run between the reruns and the remeasure, they would build
    // classes only the remeasure sees, so a test command that does not build its classes would fail without the
    // code patch and pass with it, even if the patch changes nothing. Such a command is still caught: the
    // remeasure has no build step after the code patch, so its fail-to-pass tests keep failing.
    if (!testCompilationCommands.allCompiling(container))
        return@functionalStrategy ExecutionValidationAgentResult.Rejected(RejectionReason.TestsFailedToCompile, setupCommands = initCommands)

    log("Rerunning tests with only the test patch applied...")
    val testsWithOnlyTestPatch = runTestsAgain(testsWithBothPatches, container, testOutputClassifier, testMethodSplitting)
    log("Reran tests with only tests patch applied!")

    if (testsWithOnlyTestPatch.failedToCompileWithoutCompilationCommand(testCompilationCommands))
        return@functionalStrategy ExecutionValidationAgentResult.Rejected(RejectionReason.TestsFailedToCompile, setupCommands = initCommands)
    if (!testsWithOnlyTestPatch.hasFailingTests()) {
        // A test that compiled but whose run the classifier could not read is not a fail-to-pass candidate,
        // but it is not passing either.
        val reason = if (testsWithOnlyTestPatch.hasCompilationErrors()) RejectionReason.TestsFailedToCompile else RejectionReason.AllTestsPassingWithoutCodePatch
        return@functionalStrategy ExecutionValidationAgentResult.Rejected(reason, setupCommands = initCommands)
    }
    testsWithOnlyTestPatch
        .filter { it.result == TestOutput.ERROR || it.result == TestOutput.UNKNOWN }
        .takeIf { it.isNotEmpty() }
        ?.let { dropped ->
            logger.warning {
                "These tests compiled but their run without the code patch was classified ERROR or UNKNOWN, so " +
                        "they are left out of the task. Many of them can point to a broken environment:\n" +
                        dropped.joinToString("\n") { "  ${it.name} (${it.result}): ${it.command}" }
            }
        }

    // The agent's both-patches run happened before the revert, against the stale artifacts described on
    // replayProjectSetup, so the tests are measured again here.
    log("Reapplying the code patch to remeasure the tests from a reproducible state...")
    runCatching { container.applyPatch(codePatch) }
        .getOrElse { return@functionalStrategy ExecutionValidationAgentResult.Rejected(RejectionReason.CodePatchApplicationFailed(error = it.message ?: "")) }

    val reproducibleWithBothPatches = runTestsAgain(testsWithOnlyTestPatch, container, testOutputClassifier, testMethodSplitting)

    val expectedToFlip = testsWithOnlyTestPatch.filter { it.result == TestOutput.FAILING }.map { it.name }.toSet()
    reproducibleWithBothPatches
        .filter { it.name in expectedToFlip && it.result != TestOutput.PASSING }
        .takeIf { it.isNotEmpty() }
        ?.let { notFlipped ->
            logger.warning {
                "These tests fail before the code patch and still do not pass after it, with no rebuild in " +
                        "between, so they are not fail-to-pass. Check that the command builds the modules the " +
                        "patch touches — for Maven, `-pl` needs `-am`:\n" +
                        notFlipped.joinToString("\n") { "  ${it.name}: ${it.command}" }
            }
        }

    val passing = reproducibleWithBothPatches.filter { it.result == TestOutput.PASSING }.map { it.name }.toSet()
    val withCheckedCommands = testMethodSplitting.withCheckedCommands(testsWithOnlyTestPatch, passing, container)

    evaluateFinalResult(withCheckedCommands, reproducibleWithBothPatches, initCommands, testCompilationCommands)
}

/**
 * Re-runs project setup after the code patch is reverted, so the container matches what the evaluation harness
 * runs the tests on: base commit, setup commands, test patch.
 *
 * The agent runs setup with both patches applied, so any `mvn install` publishes patched artifacts to the
 * container's local Maven repository. Reverting only resets the working tree. A single-module test run without
 * `-am` then still resolves the patched artifact, and a fail-to-pass test passes without the code patch.
 *
 * A failed command is only logged. The reverted tree plus the test patch may not build, and the test run after
 * this reports that as a compilation error, which is the more precise rejection.
 */
private suspend fun DockerContainer.replayProjectSetup(
    setupCommands: Map<String, List<String>>,
    testCommands: List<String>,
) {
    val commands = orderedProjectSetupCommands(
        setupCommands = setupCommands,
        allExecutedCommands = actions.shellCommands(),
        testCommands = testCommands,
    )
    if (commands.isEmpty()) return

    log("Replaying project setup so the reverted sources are what gets built...")
    for (command in commands) {
        // Not recorded: the history already has these commands from when the agent ran them.
        val result = runWithoutRecord(command)
        if (result.status != CommandResult.ExecutionStatus.Completed) {
            logger.warning { "Setup command failed while replaying it after the revert: $command" }
        }
    }
}

/**
 * Test commands are dropped so the replay does not re-run the tests it is preparing for.
 */
private fun orderedProjectSetupCommands(
    setupCommands: Map<String, List<String>>,
    allExecutedCommands: List<String>,
    testCommands: List<String>,
): List<String> {
    val commandOrder = allExecutedCommands.withIndex().associate { (index, cmd) -> cmd to index }
    val declared = setupCommands.values.flatten()
    val ordered = if (declared.all { it in commandOrder }) {
        declared.sortedBy { commandOrder.getValue(it) }
    } else {
        // The agent sometimes reports a command slightly differently from how it ran it, so there is no order to
        // sort by. Root-level commands go first because they usually have to run first.
        (setupCommands[""] ?: emptyList()) + setupCommands.filterKeys { it.isNotEmpty() }.values.flatten()
    }
    return ordered.filter { it !in testCommands }
}

private suspend fun AIAgentFunctionalContext.runTestCompilationLoop(
    agentExplanation: String?,
    testSuitePaths: List<String>,
): CompileTestFinishTool.Result {
    val result = runAgenticLoop<CompileTestFinishTool.Result>(
        prompt = generateCompileTestPrompt(agentExplanation, testSuitePaths),
        finishTool = CompileTestFinishTool,
    )
    logger.debug { "Compilation loop result:\n${json.encodeToString(result)}" }
    return result
}

private suspend fun AIAgentFunctionalContext.runEnvironmentSetupLoop(
    agentExplanation: String?,
    testSuitePaths: List<String>,
): EnvironmentSetupFinishTool.Result = runAgenticLoop(
    prompt = generateEnvironmentSetupPrompt(agentExplanation, testSuitePaths),
    finishTool = EnvironmentSetupFinishTool,
)

private suspend fun extractCompilationCommands(
    testResults: List<CompileTestFinishTool.TestResult>,
    container: DockerContainer,
): List<CompileTestFinishTool.TestResult> {
    return testResults.filter { (_, compilationCommand) ->
        val testCompilationCommand = container.getMatchingCommand(compilationCommand)
          // Sometimes the agent returns a slightly different version of the command it ran.
          // If so, we need to verify that the actual command it returns also runs.
          ?: container.runMissingTestCommand(compilationCommand)
        testCompilationCommand?.result?.status == CommandResult.ExecutionStatus.Completed
    }
}

private suspend fun classifyTestResults(
    testResults: List<EnvironmentSetupFinishTool.TestResult>,
    container: DockerContainer,
    testOutputClassifier: TestOutputClassifier,
    testMethodSplitting: TestMethodSplitting,
): List<TestExecutionResult> = testResults.flatMap { testMethodSplitting.split(evaluateTestResult(it, container, testOutputClassifier), container, testOutputClassifier) }


private suspend fun evaluateTestResult(
    testResult: EnvironmentSetupFinishTool.TestResult,
    container: DockerContainer,
    testOutputClassifier: TestOutputClassifier,
): TestExecutionResult.Suite {
    val testExecutionCommand = container.getMatchingCommand(testResult.testCommand)
        // Sometimes the agent returns a slightly different version of the command it ran.
        // If so, we need to verify that the actual command it returns also runs.
        ?: container.runMissingTestCommand(testResult.testCommand)

    val classifiedTestOutput = testExecutionCommand?.let {
        val output = checkNotNull(it.result) { "The output of '${it.command}' is only known while the container runs" }.output
        testOutputClassifier.classify(output).also { result -> logUnclassified(testResult.testSuiteName, result, output) }
    } ?: TestOutput.UNKNOWN.also { logger.debug { "${testResult.testSuiteName}: UNKNOWN, its command '${testResult.testCommand}' did not run" } }

    return TestExecutionResult.Suite(
        name = testResult.testSuiteName,
        command = testResult.testCommand,
        result = classifiedTestOutput
    )
}

/**
 * Always runs from the repository root, even if the agent ran the command elsewhere, because the evaluation
 * harness runs it from the root. The directory mismatch is logged, since the result otherwise looks like a
 * real test failure.
 */
private suspend fun DockerContainer.runMissingTestCommand(
    command: String
): ContainerAction.Run? {
    log("Rerunning test command (Test commands that were actually run by the agent may be slightly different from the ones the agent returned. Only rerunning non-equal ones.)")

    val repositoryRoot = baseImage.getWorkingDirectory()
    actions.filterIsInstance<ContainerAction.Run>()
        .filter { it.workingDirectory != repositoryRoot && it.command.startsWith(command.substringBefore(" 2>&1")) }
        .map { it.workingDirectory }
        .distinct()
        .takeIf { it.isNotEmpty() }
        ?.let { directories ->
            logger.warning {
                "Reported test command '$command' was only ever run from ${directories.joinToString(", ")}, " +
                        "not from $repositoryRoot. It has to work from the repository root, so the change of " +
                        "directory needs to be part of the command itself."
            }
        }

    this.run(command)
    return this.getMatchingCommand(command)
}

private suspend fun runTestsAgain(
    previousTestResults: List<TestExecutionResult>,
    container: DockerContainer,
    testOutputClassifier: TestOutputClassifier,
    testMethodSplitting: TestMethodSplitting,
): List<TestExecutionResult> {
    // The evaluation harness runs test commands from the repository root.
    return previousTestResults.groupBy { it.suiteName to it.suiteCommand }.values.flatMap { tests ->
        // One run of the suite for all its entries.
        val (result, testCases) = testMethodSplitting.rerun(container, tests)
        val suiteResult = testOutputClassifier.classify(result.output).also { logUnclassified(tests.first().suiteName, it, result.output) }
        tests.mapNotNull { it.resultOfSuiteRun(testCases, suiteResult) }
    }
}

// The classifier gives no reason, and the output of a whole run is too long for the log.
internal fun logUnclassified(name: String, result: TestOutput, output: String) {
    if (result == TestOutput.ERROR || result == TestOutput.UNKNOWN)
        logger.debug { "$name: $result, end of its output:\n${output.takeLast(UNCLASSIFIED_OUTPUT_TAIL_CHARS)}" }
}

private const val UNCLASSIFIED_OUTPUT_TAIL_CHARS = 4_000

internal fun evaluateFinalResult(
    testsWithOnlyTestPatch: List<TestExecutionResult>,
    testsWithBothPatches: List<TestExecutionResult>,
    setupCommands: Map<String, List<String>>,
    // No default value: without these commands the image's compile step does nothing, and fail-to-pass tests
    // run against the base commit's bytecode.
    testCompilationCommands: List<CompileTestFinishTool.TestResult>,
): ExecutionValidationAgentResult {
    val failToPass = getFailToPass(testsWithOnlyTestPatch, testsWithBothPatches)
    val passToPass = getPassToPass(testsWithOnlyTestPatch, testsWithBothPatches)

    return if (failToPass.isNotEmpty())
        ExecutionValidationAgentResult.Accepted(
            failToPass = failToPass.map { test ->
                TestSuite(
                    name = test.name,
                    executionCommand = test.command,
                    testCompilationCommand = testCompilationCommands.find { it.testSuiteName == test.suiteName }?.compilationCommand
                )
            },
            passToPass = passToPass.map { test ->
                TestSuite(
                    name = test.name,
                    executionCommand = test.command,
                    testCompilationCommand = testCompilationCommands.find { it.testSuiteName == test.suiteName }?.compilationCommand
                )
            },
            setupCommands = setupCommands,
        )
    else ExecutionValidationAgentResult.Rejected(RejectionReason.NoFailToPassTests, setupCommands = setupCommands)
}

private fun getFailToPass(withOnlyTestPatch: List<TestExecutionResult>, withBothPatches: List<TestExecutionResult>) =
    withOnlyTestPatch.filter { it.result == TestOutput.FAILING }.matchingTestsThatPass(withBothPatches)

private fun getPassToPass(withOnlyTestPatch: List<TestExecutionResult>, withBothPatches: List<TestExecutionResult>) =
    withOnlyTestPatch.filter { it.result == TestOutput.PASSING }.matchingTestsThatPass(withBothPatches)

private fun List<TestExecutionResult>.matchingTestsThatPass(other: List<TestExecutionResult>) =
    this.filter { test ->
        other.any { it.name == test.name && it.result == TestOutput.PASSING }
    }

private fun List<TestExecutionResult>.hasFailingTests() = this.any { it.result == TestOutput.FAILING }

private fun List<TestExecutionResult>.anyPassing() = this.any { it.result == TestOutput.PASSING }
private fun List<TestExecutionResult>.failingTestCommands() =
    this.filter { it.result != TestOutput.PASSING }

private fun List<TestExecutionResult>.hasCompilationErrors() =
    this.any { it.result == TestOutput.ERROR || it.result == TestOutput.UNKNOWN }

/**
 * The exit code of a compilation command is more reliable than the classifier, so the classifier only decides
 * for suites the agent found no working compilation command for, such as tests in a language that is not
 * compiled.
 */
private fun List<TestExecutionResult>.failedToCompileWithoutCompilationCommand(
    testCompilationCommands: List<CompileTestFinishTool.TestResult>,
): Boolean {
    val suitesWithCompilationCommand = testCompilationCommands.map { it.testSuiteName }.toSet()
    return this.filter { it.suiteName !in suitesWithCompilationCommand }.hasCompilationErrors()
}

private suspend fun List<CompileTestFinishTool.TestResult>.allCompiling(container: DockerContainer): Boolean {
    val commands = this.map { it.compilationCommand }.distinct().filter { it.isNotEmpty() }
    if (commands.isEmpty()) return true

    log("Compiling tests with only the test patch applied...")
    for (compilationCommand in commands) {
        val commandResult = container.run(compilationCommand)
        logger.debug { "Compilation command: $compilationCommand result: ${commandResult.status} output:\n${commandResult.output}" }
        if (commandResult.status != CommandResult.ExecutionStatus.Completed) return false
    }
    log("Tests with only test patch compiled successfully!")
    return true
}

internal fun DockerContainer.getMatchingCommand(command: String): ContainerAction.Run? =
    this.actions.filterIsInstance<ContainerAction.Run>().lastOrNull { it.command == command }

/**
 * Determines the test compilation commands relevant to the provided test suite paths.
 *
 * Uses an AI loop to try different commands and returns working ones.
 * If the tests are written in a language different from
 * [ProjectLanguageDetector.COMPILABLE_LANGUAGES], the compilation step is skipped.
 */
private suspend fun AIAgentFunctionalContext.determineTestCompilationCommands(
    testSuitePaths: List<String>,
    container: DockerContainer,
    projectLanguageDetector: ProjectLanguageDetector,
    agentExplanation: String?,
): List<CompileTestFinishTool.TestResult> {
    val testCompilationCommands = if (canStaticallyCompileTests(testSuitePaths, projectLanguageDetector)) {
        val compilationLoopResult = runTestCompilationLoop(agentExplanation, testSuitePaths)
        extractCompilationCommands(compilationLoopResult.compileCommands, container)
    } else {
        logger.info { "Compilation step is disabled - skipping compilation loop." }
        emptyList()
    }
    if (testCompilationCommands.isNotEmpty()) {
        logger.debug { "Successfully retrieved test compilation commands:\n${json.encodeToString(testCompilationCommands)}" }
    }
    return testCompilationCommands
}

private fun canStaticallyCompileTests(
    testSuitePaths: List<String>,
    projectLanguageDetector: ProjectLanguageDetector
): Boolean {
    val testLanguage = projectLanguageDetector.detectFromFileExtensions(testSuitePaths)
    val isCompilable = testLanguage in ProjectLanguageDetector.COMPILABLE_LANGUAGES
    logger.debug { "Detected test language: $testLanguage is compilable: $isCompilable" }
    return isCompilable
}

/** A FAIL_TO_PASS / PASS_TO_PASS candidate: a whole suite or one test method of it (see [TestMethodSplitting]). */
sealed interface TestExecutionResult {
    val name: String
    val command: String
    val result: TestOutput
    val suiteName: String
    val suiteCommand: String

    /** This entry after a run of [suiteCommand] classified as [suiteResult] that reported [testCases], or null if it is left out. */
    fun resultOfSuiteRun(testCases: Map<String, TestCase>?, suiteResult: TestOutput): TestExecutionResult?

    data class Suite(
        override val name: String,
        override val command: String,
        override val result: TestOutput,
    ) : TestExecutionResult {
        override val suiteName get() = name
        override val suiteCommand get() = command

        override fun resultOfSuiteRun(testCases: Map<String, TestCase>?, suiteResult: TestOutput) = copy(result = suiteResult)
    }

    data class TestMethod(
        override val name: String,
        override val command: String,
        override val result: TestOutput,
        override val suiteName: String,
        override val suiteCommand: String,
    ) : TestExecutionResult {
        override fun resultOfSuiteRun(testCases: Map<String, TestCase>?, suiteResult: TestOutput) =
            testCaseResultOfSuiteRun(name, testCases, suiteResult)?.let { copy(result = it) }
    }
}
