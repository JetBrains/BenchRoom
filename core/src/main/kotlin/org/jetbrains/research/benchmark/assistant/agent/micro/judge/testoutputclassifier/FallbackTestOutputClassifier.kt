package org.jetbrains.research.benchmark.assistant.agent.micro.judge.testoutputclassifier

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutput
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutputClassifier

class FallbackTestOutputClassifier(
    private val judge: AIJudge<String, TestOutput>
): TestOutputClassifier {
    override fun canClassify(testOutput: String): Boolean = true

    override suspend fun classify(testOutput: String): TestOutput = judge.evaluate(testOutput)
}