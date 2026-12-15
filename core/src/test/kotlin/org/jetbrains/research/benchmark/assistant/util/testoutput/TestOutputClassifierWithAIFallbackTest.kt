package org.jetbrains.research.benchmark.assistant.util.testoutput

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class TestOutputClassifierWithAIFallbackTest {

    val mockClassifier = mockk<TestOutputClassifier>()
    val classifier = TestOutputClassifierWithFallback(
        default = HeuristicTestOutputClassifier(),
        fallback = mockClassifier
    )

    @Test
    fun `no fallback necessary`() = runTest {
        assertEquals(TestOutput.ERROR, classifier.classify(uncompilableMavenOutput))
    }

    @Test
    fun `fallback necessary`() = runTest {
        coEvery { mockClassifier.classify(any()) } returns TestOutput.PASSING
        assertEquals(TestOutput.PASSING, classifier.classify(cowLanguageOutput))
    }

}