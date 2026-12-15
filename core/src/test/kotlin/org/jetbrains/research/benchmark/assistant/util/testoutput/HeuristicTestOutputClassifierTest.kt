package org.jetbrains.research.benchmark.assistant.util.testoutput

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class HeuristicTestOutputClassifierTest {

    val classifier = HeuristicTestOutputClassifier()


    @Test
    fun `uncompilable maven output classified as error`() = runTest {
        assertEquals(TestOutput.ERROR, classifier.classify(uncompilableMavenOutput))
    }

    @Test
    fun `failing maven output classified as failing`() = runTest {
        assertEquals(TestOutput.FAILING, classifier.classify(failingMavenOutput))
    }

    @Test
    fun `failing maven output with multiple test suites classified as failing`() = runTest {
        assertEquals(
            TestOutput.FAILING,
            classifier.classify(failingMavenOutputWithMultipleTestSuites)
        )
    }

    @Test
    fun `passing maven output classified as passing`() = runTest {
        assertEquals(TestOutput.PASSING, classifier.classify(passingMavenOutput))
    }

    @Test
    fun `ANSI escaped codes are cleaned`() = runTest {
        assertEquals(TestOutput.PASSING, classifier.classify(mavenTestOutputWithEscapeCodes))
    }

    @Test
    fun `maven output with no tests ran classified as error`() = runTest {
        assertEquals(TestOutput.ERROR, classifier.classify(noTestsRanMavenOutput))
    }

    @Test
    fun `uncompilable gradle output classified as error`() = runTest {
        assertEquals(TestOutput.ERROR, classifier.classify(uncompilableGradleOutput))
    }

    @Test
    fun `failing gradle output classified as failing`() = runTest {
        assertEquals(TestOutput.FAILING, classifier.classify(failingGradleOutput))
    }

    @Test
    fun `passing gradle output classified as passing`() = runTest {
        assertEquals(TestOutput.PASSING, classifier.classify(passingGradleOutput))
    }

    @Test
    fun `unknown task gradle output classified as error`() = runTest {
        assertEquals(TestOutput.ERROR, classifier.classify(noTestsRanGradleOutput))
    }

    @Test
    fun `unknown build system output classified as unknown`() = runTest {
        assertEquals(TestOutput.UNKNOWN, classifier.classify(cowLanguageOutput))
    }

    @Test
    fun `pytest output classified as passing`() = runTest {
        assertEquals(TestOutput.PASSING, classifier.classify(passingPytestOutput))
    }

    @Test
    fun `pytest output classified as error`() = runTest {
        assertEquals(TestOutput.ERROR, classifier.classify(errorPytestOutput))
    }
    
    @Test
    fun `pytest output classified as failure`() = runTest {
        assertEquals(TestOutput.FAILING, classifier.classify(failurePytestOutput))
    }

    @Test
    fun `tests cmd output with ignored exceptions classified as passing`() = runTest {
        assertEquals(TestOutput.PASSING, classifier.classify(testsCmdOutput("*** All tests passed ***", testsCmdIgnoredException)))
    }

    @Test
    fun `tests cmd output with a failed test classified as failing`() = runTest {
        val failed = "##teamcity[testFailed name='a.B.test()' duration='1' details='boom']"
        assertEquals(TestOutput.FAILING, classifier.classify(testsCmdOutput("*** All tests passed ***", failed)))
    }

    @Test
    fun `tests cmd output of a failed run classified as failing`() = runTest {
        val failed = """Exception in thread "main" java.lang.RuntimeException: Tests failed (JUnit5 exit code: 1, JUnit3+4 exit code: 42)"""
        assertEquals(TestOutput.FAILING, classifier.classify(testsCmdOutput(failed)))
    }

    @Test
    fun `tests cmd output where every test is ignored is left to the fallback`() = runTest {
        val onlyIgnored = """
            ##teamcity[testStarted name='a.B.test()' captureStandardOutput='true']
            ##teamcity[testIgnored name='a.B.test()' message='is @Disabled']
            ##teamcity[testFinished name='a.B.test()' duration='0']
        """.trimIndent()
        assertEquals(TestOutput.UNKNOWN, classifier.classify("$onlyIgnored\n*** All tests passed ***"))
    }

    private val testsCmdIgnoredException = """
        [03:56:22]: ##teamcity[testStarted name='(java.lang.Throwable: file/doc text length different)' flowId='1']
        [03:56:22]: ##teamcity[testIgnored name='(java.lang.Throwable: file/doc text length different)' message='' flowId='1']
    """.trimIndent()

    private fun testsCmdOutput(vararg tail: String) = """
        ##teamcity[testSuiteStarted name='com.intellij.tests.BootstrapTests']
        ##teamcity[testStarted name='a.B.test()' captureStandardOutput='true']
        ##teamcity[testFinished name='a.B.test()' duration='58670']
        ##teamcity[testStarted name='JUnit5TeamCityRunnerForTestAllSuite.assertNoUnhandledExceptions' captureStandardOutput='true']
        ##teamcity[testFinished name='JUnit5TeamCityRunnerForTestAllSuite.assertNoUnhandledExceptions' duration='0']
    """.trimIndent() + "\n" + tail.joinToString("\n")
}
