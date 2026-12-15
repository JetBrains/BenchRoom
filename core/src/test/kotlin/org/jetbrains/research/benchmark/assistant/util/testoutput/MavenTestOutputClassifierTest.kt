package org.jetbrains.research.benchmark.assistant.util.testoutput

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class MavenTestOutputClassifierTest {

    private val classifier = MavenTestOutputClassifier()

    @Test
    fun `a single passing summary is passing`() = runTest {
        assertEquals(
            TestOutput.PASSING,
            classifier.classify(
                """
                Tests run: 3, Failures: 0, Errors: 0, Skipped: 0
                [INFO] BUILD SUCCESS
                """.trimIndent()
            ),
        )
    }

    @Test
    fun `a failure anywhere in the output is failing`() = runTest {
        assertEquals(
            TestOutput.FAILING,
            classifier.classify(
                """
                Tests run: 3, Failures: 1, Errors: 0, Skipped: 0
                [INFO] BUILD FAILURE
                """.trimIndent()
            ),
        )
    }

    @Test
    fun `a reactor build whose last module ran nothing is still passing`() = runTest {
        val reactorOutput = """
            [INFO] Building server-core
            Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
            [INFO] Building server-test-tests
            Tests run: 0, Failures: 0, Errors: 0, Skipped: 0
            [INFO] BUILD SUCCESS
        """.trimIndent()

        assertEquals(TestOutput.PASSING, classifier.classify(reactorOutput))
    }

    @Test
    fun `a failure in an earlier reactor module is not masked by a later empty one`() = runTest {
        val reactorOutput = """
            Tests run: 4, Failures: 2, Errors: 0, Skipped: 0
            Tests run: 0, Failures: 0, Errors: 0, Skipped: 0
            [INFO] BUILD FAILURE
        """.trimIndent()

        assertEquals(TestOutput.FAILING, classifier.classify(reactorOutput))
    }

    @Test
    fun `a failed build is not passing even when an earlier reactor module passed`() = runTest {
        val reactorOutput = """
            [INFO] Building server-core
            Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
            [INFO] Building server-test-tests
            Tests run: 0, Failures: 0, Errors: 0, Skipped: 0
            [INFO] BUILD FAILURE
            [ERROR] Failed to execute goal org.apache.maven.plugins:maven-surefire-plugin:2.22.2:test (default-test) on project server-test-tests: No tests were executed!
        """.trimIndent()

        assertEquals(TestOutput.ERROR, classifier.classify(reactorOutput))
    }

    @Test
    fun `a build that ran no tests at all is an error`() = runTest {
        assertEquals(
            TestOutput.ERROR,
            classifier.classify("Tests run: 0, Failures: 0, Errors: 0, Skipped: 0\n[INFO] BUILD SUCCESS"),
        )
    }

    @Test
    fun `a build where every test was skipped is an error`() = runTest {
        assertEquals(
            TestOutput.ERROR,
            classifier.classify(
                """
                [INFO] Running com.example.SumTest
                Tests run: 3, Failures: 0, Errors: 0, Skipped: 3, Time elapsed: 0.012 s -- in com.example.SumTest
                [INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 3
                [INFO] BUILD SUCCESS
                """.trimIndent()
            ),
        )
    }

    @Test
    fun `a build where only some tests were skipped is passing`() = runTest {
        assertEquals(
            TestOutput.PASSING,
            classifier.classify(
                """
                Tests run: 3, Failures: 0, Errors: 0, Skipped: 2
                [INFO] BUILD SUCCESS
                """.trimIndent()
            ),
        )
    }

    @Test
    fun `output without any surefire summary is unknown so the AI fallback can decide`() = runTest {
        assertEquals(
            TestOutput.UNKNOWN,
            classifier.classify(
                """
                [INFO] Reactor Summary:
                [INFO] server-test-tests .................. SUCCESS [ 10.417 s]
                [INFO] BUILD SUCCESS
                """.trimIndent()
            ),
        )
    }

    @Test
    fun `a build that failed before reporting anything is an error`() = runTest {
        assertEquals(
            TestOutput.ERROR,
            classifier.classify(
                """
                [ERROR] SumTest.kt:28:25 Unresolved reference 'product'.
                [INFO] BUILD FAILURE
                """.trimIndent()
            ),
        )
    }

    @Test
    fun `unknown output reaches the fallback classifier`() = runTest {
        val fallback = object : TestOutputClassifier {
            override fun canClassify(testOutput: String) = true
            override suspend fun classify(testOutput: String) = TestOutput.PASSING
        }
        val withFallback = TestOutputClassifierWithFallback(HeuristicTestOutputClassifier(), fallback)

        assertEquals(TestOutput.PASSING, withFallback.classify("[INFO] BUILD SUCCESS"))
    }
}
