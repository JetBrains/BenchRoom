package org.jetbrains.research.benchmark.assistant.util.testoutput

internal class PytestTestOutputClassifier : TestOutputClassifier {
    // Without these, failing tests at the base commit would fail the bake of every Python task. They match the summary line with the `====` banner
    // or without it under `-q` ("1 failed, 7 passed in 0.42s"), and, under `-qq`, which prints no summary line,
    // a failed test ("FAILED tests/test_calc.py::test_sum") or a fixture that failed around a test ("ERROR at
    // setup of test_db"). A collection error stays fatal: its summary ("1 error in 0.12s") counts no passed or
    // failed tests, and its section is "ERROR collecting", even when its result line names a test class
    // ("ERROR tests/test_calc.py::TestCalc"), and also when the filter deselected every test ("2 deselected, 1 error").
    override val buildProgressPatterns = mapOf(
        BuildProgress.NO_TESTS_RAN to Regex(
            "no tests ran|^[=\\s]*\\d+ deselected(?:, \\d+ (?!errors?\\b)[a-z]+)* in [\\d.]+ ?s",
            setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
        ),
        BuildProgress.TESTS_RAN to Regex(
            "^[=\\s]*(?:\\d+ [a-z]+, )*\\d+ (?:failed|passed)(?:, \\d+ [a-z]+)* in [\\d.]+ ?s" +
                "|^FAILED \\S+::\\S+|ERROR at (?:setup|teardown) of ",
            setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
        ),
    )

    override fun canClassify(testOutput: String): Boolean {
        return testOutput.contains(Regex("(=)+\\s(\\d)+ (passed|failed|skipped|xfailed|xpassed|rerun|error|warning|unknown)"))
    }

    override suspend fun classify(testOutput: String): TestOutput {
        // The result line from pytest is a horrible nightmare, it follows the following scheme
        // ==== 42 failed, 42 passed, 42 skipped, 42 xfailed, 42 xpassed, 42 rerun, 42 error, 42 warning, 42 unknown in 42.23s ====
        // where each group is optional except for the `in 42.23s` part and the `=`s that centre the line.
        val lineRegex = Regex("(=)+\\s(\\d+) (failed|passed)")
        if (lineRegex.findAll(testOutput).lastOrNull() == null) return TestOutput.ERROR

        // If pytest's output contains a line starting with an `E` and any of these exception names, we consider it the
        // result to be erroneous; this requires special handling because they won't be counted as `error` in the status
        // line but as `failing`.
        val errorRegex = Regex("E\\s+(AttributeError|ImportError|ModuleNotFoundError|SyntaxError|TypeError): (.*)")
        if (errorRegex.findAll(testOutput).lastOrNull() != null) return TestOutput.ERROR

        val failed = Regex("(\\d+) failed").findAll(testOutput).lastOrNull()?.groupValues?.get(1)?.toInt() ?: 0
        val passed = Regex("(\\d+) passed").findAll(testOutput).lastOrNull()?.groupValues?.get(1)?.toInt() ?: 0
        val errors = Regex("(\\d+) error").findAll(testOutput).lastOrNull()?.groupValues?.get(1)?.toInt() ?: 0

        if (passed == 0) return TestOutput.ERROR
        if (failed + errors == 0) return TestOutput.PASSING

        return TestOutput.FAILING
    }
}