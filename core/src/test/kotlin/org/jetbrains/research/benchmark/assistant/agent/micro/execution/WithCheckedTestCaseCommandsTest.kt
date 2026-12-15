package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestCase
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutput
import kotlin.test.Test
import kotlin.test.assertEquals

class WithCheckedTestCaseCommandsTest {

    private val suite = "./bazel.cmd test //a:b_test --test_filter=p.C"
    private fun method(name: String, result: TestOutput = TestOutput.FAILING, command: String = "./bazel.cmd test //a:b_test --test_filter='p.C#$name'") =
        TestExecutionResult.TestMethod(name = "p.C#$name", command = command, result = result, suiteName = "p.C", suiteCommand = suite)

    @Test
    fun `a command that does not report its method as passing is replaced by the suite command`() = runTest {
        val ran = mutableListOf<String>()
        val tests = listOf(
            method("plain"),
            // `documentIsLoadedFromJarEntry(Path)`: the runner finds no zero-argument method, so the filter runs nothing.
            method("injected", TestOutput.PASSING),
            method("failingAfterFix"),
            method("parameterized[1]", command = suite),
            TestExecutionResult.Suite(name = "p.Suite", command = "run suite", result = TestOutput.FAILING),
        )
        val checked = tests.withCheckedTestCaseCommands(setOf("p.C#plain", "p.C#injected", "p.C#parameterized[1]", "p.Suite")) { command ->
            ran += command
            if ("#plain" in command) mapOf("p.C#plain" to TestCase(TestOutput.PASSING)) else null
        }

        assertEquals(listOf(tests[0].command, tests[1].command), ran)
        assertEquals(listOf(tests[0].command, suite, tests[2].command, suite, "run suite"), checked.map { it.command })
    }

    @Test
    fun `pass to pass methods of a suite with too many of them get the suite command unchecked, fail to pass ones are checked`() = runTest {
        val ran = mutableListOf<String>()
        val tests = listOf(method("f2p"), method("p2p1", TestOutput.PASSING), method("p2p2", TestOutput.PASSING))
        val checked = tests.withCheckedTestCaseCommands(tests.map { it.name }.toSet(), maxCheckedPassToPassPerSuite = 1) { command ->
            ran += command
            mapOf("p.C#f2p" to TestCase(TestOutput.PASSING))
        }

        assertEquals(listOf(tests[0].command), ran)
        assertEquals(listOf(tests[0].command, suite, suite), checked.map { it.command })
    }
}
