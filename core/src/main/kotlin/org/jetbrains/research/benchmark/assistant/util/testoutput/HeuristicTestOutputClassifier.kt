package org.jetbrains.research.benchmark.assistant.util.testoutput


class HeuristicTestOutputClassifier : TestOutputClassifier {

    val testOutputClassifierRegistry = listOf(
        TestsCmdTestOutputClassifier(),
        MavenTestOutputClassifier(),
        GradleTestOutputClassifier(),
        PytestTestOutputClassifier()
    )

    override suspend fun classify(testOutput: String): TestOutput {
        val cleanTestOutput = stripAnsi(testOutput)
        for (classifier in testOutputClassifierRegistry) {
            if (classifier.canClassify(cleanTestOutput)) {
                return classifier.classify(cleanTestOutput)
            }
        }
        return TestOutput.UNKNOWN
    }

    override fun canClassify(testOutput: String): Boolean = true

    /**
     * Asks every build system, without [canClassify]: a build that died early may not print what [canClassify]
     * looks for. Each answer is that build system's earliest [BuildProgress], so the earliest of them is the first
     * one found in the output, whatever the order of the registry.
     */
    override fun buildProgress(testOutput: String): BuildProgress? {
        // The patterns expect \n line ends, so CRLF output is normalised first.
        val cleanTestOutput = stripAnsi(testOutput).replace("\r\n", "\n")
        return testOutputClassifierRegistry.mapNotNull { it.buildProgress(cleanTestOutput) }.minOrNull()
    }
}

