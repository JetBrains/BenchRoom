package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.tools.CommandResult
import org.jetbrains.research.benchmark.assistant.util.createFileLogger
import org.jetbrains.research.benchmark.assistant.util.testoutput.BazelTestCaseResults
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestCase
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutput
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutputClassifier

private val logger = LoggerFactory.createFileLogger()

/** Whether the suites the agent found are FAIL_TO_PASS / PASS_TO_PASS entries themselves, or their test methods are. */
internal interface TestMethodSplitting {

    /** The entries of [suite], whose result is that of the agent's run with both patches. */
    suspend fun split(suite: TestExecutionResult.Suite, container: DockerContainer, testOutputClassifier: TestOutputClassifier): List<TestExecutionResult>

    /** Runs the suite command of [tests] (entries of one suite) and returns its result with the test methods this run reported, if [tests] need them. */
    suspend fun rerun(container: DockerContainer, tests: List<TestExecutionResult>): Pair<CommandResult, Map<String, TestCase>?>

    /** [tests] with a command that runs the entry it belongs to; [passingWithBothPatches]: names of the entries passing with both patches. */
    suspend fun withCheckedCommands(tests: List<TestExecutionResult>, passingWithBothPatches: Set<String>, container: DockerContainer): List<TestExecutionResult>
}

internal object NoTestMethodSplitting : TestMethodSplitting {

    override suspend fun split(suite: TestExecutionResult.Suite, container: DockerContainer, testOutputClassifier: TestOutputClassifier) = listOf(suite)

    override suspend fun rerun(container: DockerContainer, tests: List<TestExecutionResult>) = container.run(tests.first().suiteCommand) to null

    override suspend fun withCheckedCommands(tests: List<TestExecutionResult>, passingWithBothPatches: Set<String>, container: DockerContainer) = tests
}

/** One entry per test method, each with a command that runs only that method, so a partial fix shows up in FAIL_TO_PASS / PASS_TO_PASS. */
internal class BazelTestMethodSplitting(private val testCaseResults: BazelTestCaseResults) : TestMethodSplitting {

    /** Keeps the suite if its run reports no methods or the methods contradict the suite's classification. */
    override suspend fun split(suite: TestExecutionResult.Suite, container: DockerContainer, testOutputClassifier: TestOutputClassifier): List<TestExecutionResult> {
        // The test.xml of the agent's own run if it wrote one; otherwise run the command again.
        val agentCases = container.getMatchingCommand(suite.command)?.let { testCaseResults.resultsOf(container, it) }
        val (suiteResult, cases) = agentCases?.let { suite.result to it }
            ?: testCaseResults.run(container, suite.command).let { (run, cases) ->
                testOutputClassifier.classify(run.output).also { logUnclassified(suite.name, it, run.output) } to cases
            }
        val consistent = when (suiteResult) {
            TestOutput.PASSING -> cases?.values?.all { it.result == TestOutput.PASSING } == true
            TestOutput.FAILING -> cases?.values?.any { it.result == TestOutput.FAILING } == true
            else -> false
        }
        if (!consistent) return listOf(suite.copy(result = suiteResult))
        return cases!!.map { (case, testCase) ->
            TestExecutionResult.TestMethod(
                name = case,
                command = testCaseResults.commandFor(suite.command, case, testCase),
                result = testCase.result,
                suiteName = suite.name,
                suiteCommand = suite.command,
            )
        }
    }

    // A suite kept whole needs no test.xml, so its command runs once, as without splitting.
    override suspend fun rerun(container: DockerContainer, tests: List<TestExecutionResult>) =
        if (tests.none { it is TestExecutionResult.TestMethod }) NoTestMethodSplitting.rerun(container, tests)
        else testCaseResults.run(container, tests.first().suiteCommand)

    override suspend fun withCheckedCommands(tests: List<TestExecutionResult>, passingWithBothPatches: Set<String>, container: DockerContainer): List<TestExecutionResult> {
        logger.info { "Checking that the command of each test method runs it..." }
        return tests.withCheckedTestCaseCommands(passingWithBothPatches) { testCaseResults.run(container, it).second }
    }
}

/**
 * Validation runs the suite command only, so a method's own command (`--test_filter='Class#method'`) is run here once,
 * with both patches, for the methods that become FAIL_TO_PASS / PASS_TO_PASS. JUnit5BazelRunner selects `Class#method`
 * as a method without parameters, and `test.xml` leaves out injected ones (`m(@TempDir Path)` is named `m`), so a
 * command that does not report its method as PASSING is replaced by the suite command.
 * Each check is a Bazel run, so PASS_TO_PASS methods of a suite with more than [maxCheckedPassToPassPerSuite] of them
 * (generated test classes have thousands) get the suite command unchecked; FAIL_TO_PASS methods are always checked.
 */
internal suspend fun List<TestExecutionResult>.withCheckedTestCaseCommands(
    passingWithBothPatches: Set<String>,
    maxCheckedPassToPassPerSuite: Int = MAX_CHECKED_PASS_TO_PASS_PER_SUITE,
    resultsOf: suspend (command: String) -> Map<String, TestCase>?,
): List<TestExecutionResult> {
    fun TestExecutionResult.TestMethod.hasOwnCommand() = command != suiteCommand && name in passingWithBothPatches
    val uncheckedSuites = filterIsInstance<TestExecutionResult.TestMethod>().filter { it.hasOwnCommand() && it.result == TestOutput.PASSING }
        .groupingBy { it.suiteCommand }.eachCount()
        .filterValues { it > maxCheckedPassToPassPerSuite }.keys
    if (uncheckedSuites.isNotEmpty()) logger.info { "Not checking the PASS_TO_PASS method commands of $uncheckedSuites (too many methods)" }
    return map { test ->
        when {
            test !is TestExecutionResult.TestMethod || !test.hasOwnCommand() || (test.result != TestOutput.PASSING && test.result != TestOutput.FAILING) -> test
            test.result == TestOutput.PASSING && test.suiteCommand in uncheckedSuites -> test.copy(command = test.suiteCommand)
            resultsOf(test.command)?.get(test.name)?.result == TestOutput.PASSING -> test
            else -> test.copy(command = test.suiteCommand).also { logger.info { "${test.name}: its own command does not run it, using the suite command" } }
        }
    }
}

private const val MAX_CHECKED_PASS_TO_PASS_PER_SUITE = 20

/**
 * A method the suite run did not report gets the suite's classification unless that is PASSING:
 * a method killed by a timeout or a JVM crash writes no result and is FAILING, not UNKNOWN.
 * Under a PASSING suite it is left out (null), so it is neither F2P nor P2P: invocation names contain their
 * arguments, so an invocation of one run only is normal (an enum constant the code patch adds, `Foo@6d06d69c`).
 */
internal fun testCaseResultOfSuiteRun(name: String, results: Map<String, TestCase>?, suiteResult: TestOutput): TestOutput? =
    results?.get(name)?.result ?: suiteResult.takeIf { it != TestOutput.PASSING }
