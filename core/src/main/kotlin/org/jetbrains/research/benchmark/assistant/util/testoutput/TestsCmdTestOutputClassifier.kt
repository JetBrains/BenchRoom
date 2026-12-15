package org.jetbrains.research.benchmark.assistant.util.testoutput

/**
 * Output of `tests.cmd` (JUnit5TeamCityRunner). The output of a UI test is tens of thousands of lines of logs
 * and ignored exceptions, and the LLM classifier answered PASSING and FAILING for two runs of the same command, so
 * the runner's own verdict is read instead: `##teamcity[testFailed` or `Tests failed` for FAILING,
 * `*** All tests passed ***` plus at least one test that ran for PASSING.
 */
internal class TestsCmdTestOutputClassifier : TestOutputClassifier {
    override fun canClassify(testOutput: String): Boolean =
        TEST_STARTED in testOutput && (ALL_PASSED in testOutput || isFailing(testOutput))

    override suspend fun classify(testOutput: String): TestOutput = when {
        isFailing(testOutput) -> TestOutput.FAILING
        // UNKNOWN leaves a run that executed no test (everything @Disabled or filtered out) to the fallback classifier.
        ALL_PASSED in testOutput && anyTestRan(testOutput) -> TestOutput.PASSING
        else -> TestOutput.UNKNOWN
    }

    private fun isFailing(testOutput: String) = TEST_FAILED in testOutput || TESTS_FAILED.containsMatchIn(testOutput)

    // Exceptions the runner maps to a known issue are reported as a test that is started and ignored.
    private fun anyTestRan(testOutput: String): Boolean {
        val ignored = TEST_IGNORED_NAME.findAll(testOutput).map { it.groupValues[1] }.toSet()
        return TEST_STARTED_NAME.findAll(testOutput).map { it.groupValues[1] }
            .any { it !in ignored && !it.startsWith(RUNNER_CHECK_PREFIX) }
    }

    private companion object {
        const val ALL_PASSED = "*** All tests passed ***"
        const val TEST_STARTED = "##teamcity[testStarted"
        const val TEST_FAILED = "##teamcity[testFailed"
        // The runner's own check, reported after the last test.
        const val RUNNER_CHECK_PREFIX = "JUnit5TeamCityRunner"
        val TESTS_FAILED = Regex("""RuntimeException: Tests failed \(JUnit5 exit code""")
        val TEST_STARTED_NAME = Regex("""##teamcity\[testStarted name='([^']*)'""")
        val TEST_IGNORED_NAME = Regex("""##teamcity\[testIgnored name='([^']*)'""")
    }
}
