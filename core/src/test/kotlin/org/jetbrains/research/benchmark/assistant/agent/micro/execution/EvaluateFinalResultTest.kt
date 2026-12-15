package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import org.jetbrains.research.benchmark.assistant.tools.subgraph.CompileTestFinishTool
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class EvaluateFinalResultTest {

    private val suiteCommand = "./bazel.cmd test //a:b_test --test_filter=p.C"
    private fun method(name: String, result: TestOutput) = TestExecutionResult.TestMethod(
        name = "p.C#$name", command = "./bazel.cmd test //a:b_test --test_filter='p.C#$name'", result = result, suiteName = "a:p.C", suiteCommand = suiteCommand,
    )

    @Test
    fun `test methods get the compilation command of their suite`() {
        val compilation = listOf(CompileTestFinishTool.TestResult(testSuiteName = "a:p.C", compilationCommand = "./bazel.cmd build //a:b_test"))
        val result = evaluateFinalResult(
            testsWithOnlyTestPatch = listOf(method("f2p", TestOutput.FAILING), method("p2p", TestOutput.PASSING)),
            testsWithBothPatches = listOf(method("f2p", TestOutput.PASSING), method("p2p", TestOutput.PASSING)),
            setupCommands = emptyMap(),
            testCompilationCommands = compilation,
        )

        assertIs<ExecutionValidationAgentResult.Accepted>(result)
        assertEquals(listOf("./bazel.cmd build //a:b_test", "./bazel.cmd build //a:b_test"), (result.failToPass + result.passToPass).map { it.testCompilationCommand })
    }
}
