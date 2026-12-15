package org.jetbrains.research.benchmark.assistant.util.testoutput

internal class MavenTestOutputClassifier : TestOutputClassifier {

    override val buildProgressPatterns = mapOf(
        // `-Dtest=X` matching nothing; with -Dsurefire.failIfNoSpecifiedTests=false it is "No tests to run."
        BuildProgress.NO_TESTS_RAN to Regex(
            "No tests matching pattern|No tests were executed|No tests to run",
            RegexOption.IGNORE_CASE,
        ),
        BuildProgress.TESTS_RAN to Regex(
            "Tests run:\\s*\\d+|T E S T S|^\\[INFO\\] Results:",
            setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
        ),
        // A compiler plugin whose own dependencies can't be fetched fails under its goal too ("...
        // maven-compiler-plugin:3.11.0:compile failed: Plugin ... or one of its dependencies could not be resolved").
        // Nothing was compiled then, so it is a resolution failure.
        BuildProgress.COMPILE_FAILED to Regex(
            "Failed to execute goal (?![^\\n]*could not be resolved)[^\\n]*(?:maven-compiler-plugin|kotlin-maven-plugin)[^\\n]*" +
                "|^\\[ERROR\\] COMPILATION ERROR",
            setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
        ),
        BuildProgress.RESOLUTION_FAILED to Regex(
            "Could not resolve dependencies|Non-resolvable (?:parent )?POM|Could not find artifact" +
                "|Cannot access [^\\n]* in offline mode|The following artifacts could not be resolved" +
                "|or one of its dependencies could not be resolved",
            RegexOption.IGNORE_CASE,
        ),
    )

    override suspend fun classify(testOutput: String): TestOutput {
        val regex = Regex("Tests run: (\\d+), Failures: (\\d+), Errors: (\\d+), Skipped: (\\d+)")
        val matches = regex.findAll(testOutput).toList()

        if (matches.isEmpty()) return when {
            // The build failed before surefire reported anything, for example on a compilation error.
            testOutput.contains(BUILD_FAILURE) -> TestOutput.ERROR
            // The build succeeded without a summary, which happens when a project writes test output to files
            // or uses its own reporter. UNKNOWN lets TestOutputClassifierWithFallback ask the AI classifier.
            else -> TestOutput.UNKNOWN
        }

        // With `-pl <module> -am` every upstream module prints its own summary, and the last one is often a
        // module that ran no tests, so all summaries are summed. Per-class and per-module lines get counted
        // twice, which is fine because only zero totals and failures matter.
        val testsRun = matches.sumOf { it.groupValues[1].toInt() }
        val failuresAndErrors = matches.sumOf { it.groupValues[2].toInt() + it.groupValues[3].toInt() }
        val skipped = matches.sumOf { it.groupValues[4].toInt() }

        // Surefire counts skipped tests inside `Tests run`, so a suite where everything was disabled or
        // filtered out still reports a non-zero total next to BUILD SUCCESS. Double counting scales both
        // numbers equally, so the difference is still zero exactly when nothing executed.
        if (testsRun - skipped == 0) return TestOutput.ERROR
        // After summing, a passing upstream module can hide a target module where surefire found no tests.
        if (failuresAndErrors == 0) {
            return if (testOutput.contains(BUILD_SUCCESS)) TestOutput.PASSING else TestOutput.ERROR
        }

        return TestOutput.FAILING
    }

    override fun canClassify(testOutput: String): Boolean {
        return testOutput.contains(BUILD_SUCCESS) || testOutput.contains(BUILD_FAILURE)
    }

    private companion object {
        const val BUILD_SUCCESS = "[INFO] BUILD SUCCESS"
        const val BUILD_FAILURE = "[INFO] BUILD FAILURE"
    }

}