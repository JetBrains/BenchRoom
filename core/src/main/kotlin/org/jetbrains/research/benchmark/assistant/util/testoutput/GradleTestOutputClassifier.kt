package org.jetbrains.research.benchmark.assistant.util.testoutput

internal class GradleTestOutputClassifier : TestOutputClassifier {
    // Gradle resolves a configuration inside the task that needs it, so a dependency that can't be fetched fails a
    // compile task too ("Execution failed for task ':compileJava'. > Could not resolve all files for configuration
    // ':compileClasspath'."). Such a failure is a resolution failure, not a compile failure,
    // also when the Kotlin plugin nests it under a cause of its own ("> Error while evaluating property ...").
    override val buildProgressPatterns = mapOf(
        BuildProgress.NO_TESTS_RAN to Regex("No tests found for given includes", RegexOption.IGNORE_CASE),
        BuildProgress.TESTS_RAN to Regex("\\d+ tests? completed|Test summary:|tests? completed,", RegexOption.IGNORE_CASE),
        BuildProgress.COMPILE_FAILED to Regex(
            "Execution failed for task '[^']*:compile\\w*'(?!\\.?[ \\t]*\\n(?:[ \\t]*>[^\\n]*\\n)*?[ \\t]*> Could not resolve)",
            RegexOption.IGNORE_CASE,
        ),
        BuildProgress.RESOLUTION_FAILED to Regex(
            "Could not resolve all (?:files|dependencies|artifacts) for configuration" +
                "|No cached version of [\\w.-]+:[\\w.-]+:\\S+ available for offline mode",
            RegexOption.IGNORE_CASE,
        ),
    )

    override fun canClassify(testOutput: String): Boolean {
        return testOutput.contains("BUILD SUCCESSFUL in") || testOutput.contains("BUILD FAILED in")
    }

    override suspend fun classify(testOutput: String): TestOutput {
        if (testOutput.contains("BUILD SUCCESSFUL")) return TestOutput.PASSING
        if (Regex("> Task :compile\\w* FAILED").containsMatchIn(testOutput)) return TestOutput.ERROR
        if (Regex("Execution failed for task '[\\w:-]*compile\\w*'").containsMatchIn(testOutput)) return TestOutput.ERROR
        if (Regex("Task '.+' not found").containsMatchIn(testOutput)) return TestOutput.ERROR

        val regex = Regex("(\\d+) tests completed, (\\d+) failed")
        val match = regex.findAll(testOutput).lastOrNull() ?: return TestOutput.UNKNOWN

        val testsRun = match.groupValues[1].toInt()
        val failures = match.groupValues[2].toInt()

        if (testsRun == 0) return TestOutput.ERROR
        if (failures == 0) return TestOutput.PASSING

        return TestOutput.FAILING
    }
}