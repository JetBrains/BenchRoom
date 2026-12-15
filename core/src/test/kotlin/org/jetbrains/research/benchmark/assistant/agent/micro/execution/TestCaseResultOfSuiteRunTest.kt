package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import org.jetbrains.research.benchmark.assistant.util.testoutput.TestCase
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TestCaseResultOfSuiteRunTest {

    private val results = mapOf("C#reported" to TestCase(TestOutput.PASSING))

    @Test
    fun `a reported method keeps its own result even if the suite failed`() {
        assertEquals(TestOutput.PASSING, testCaseResultOfSuiteRun("C#reported", results, TestOutput.FAILING))
    }

    @Test
    fun `an unreported method under a failing suite is failing, not a compilation error`() {
        assertEquals(TestOutput.FAILING, testCaseResultOfSuiteRun("C#timedOut", results, TestOutput.FAILING))
        assertEquals(TestOutput.FAILING, testCaseResultOfSuiteRun("C#timedOut", null, TestOutput.FAILING))
    }

    @Test
    fun `an unreported method takes an error classification of the suite`() {
        assertEquals(TestOutput.ERROR, testCaseResultOfSuiteRun("C#missing", results, TestOutput.ERROR))
    }

    @Test
    fun `an unreported method under a passing suite is left out`() {
        // E.g. `m.[5] NEW_VALUE` of an enum constant the code patch adds: the test-patch-only run has no such invocation.
        assertNull(testCaseResultOfSuiteRun("C#m.[5] NEW_VALUE", results, TestOutput.PASSING))
    }
}
