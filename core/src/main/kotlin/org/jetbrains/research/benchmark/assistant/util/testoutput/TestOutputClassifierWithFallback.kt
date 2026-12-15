package org.jetbrains.research.benchmark.assistant.util.testoutput

class TestOutputClassifierWithFallback(
    private val default: TestOutputClassifier,
    private val fallback: TestOutputClassifier
) : TestOutputClassifier {


    override fun canClassify(testOutput: String): Boolean = true

    override suspend fun classify(testOutput: String): TestOutput {
        val heuristicResult = default.classify(testOutput)
        if (heuristicResult != TestOutput.UNKNOWN) return heuristicResult
        return fallback.classify(testOutput)
    }

}
