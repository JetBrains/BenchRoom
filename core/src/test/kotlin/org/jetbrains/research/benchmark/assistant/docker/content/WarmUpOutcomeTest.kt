package org.jetbrains.research.benchmark.assistant.docker.content

import org.jetbrains.research.benchmark.assistant.util.testoutput.HeuristicTestOutputClassifier
import kotlin.test.Test
import kotlin.test.assertEquals

/** The warm-up's own part of the verdict: the timeout, the exit code, and which outcomes fail the bake. */
class WarmUpOutcomeTest {

    private val classifier = HeuristicTestOutputClassifier()

    @Test
    fun `exit code zero wins over failure text`() {
        val output =
            "16 tests completed, 3 failed\n" +
            "BUILD FAILED in 1s"

        assertEquals(WarmUpOutcome.OK, warmUpOutcome(exitCode = 0, timedOut = false, output = output, classifier = classifier))
    }

    @Test
    fun `timeout wins over everything`() {
        val output =
            "[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0"

        assertEquals(WarmUpOutcome.TIMEOUT, warmUpOutcome(exitCode = -1, timedOut = true, output = output, classifier = classifier))
    }

    @Test
    fun `a timeout wins even when the exit code says the command passed`() {
        assertEquals(WarmUpOutcome.TIMEOUT, warmUpOutcome(exitCode = 0, timedOut = true, output = "", classifier = classifier))
    }

    @Test
    fun `a failed command takes its outcome from how far the build got`() {
        val noTests = "> No tests found for given includes: [CalculatorTest](--tests filter)"

        assertEquals(WarmUpOutcome.NO_TESTS, warmUpOutcome(exitCode = 1, timedOut = false, output = noTests, classifier = classifier))
        assertEquals(WarmUpOutcome.BUILD_FAILED, warmUpOutcome(exitCode = 1, timedOut = false, output = "", classifier = classifier))
    }

    @Test
    fun `only the outcomes that leave the caches cold fail the bake`() {
        val fatal = WarmUpOutcome.entries.filter { warmUpVerdict(it).failsBake }.toSet()

        assertEquals(setOf(WarmUpOutcome.TIMEOUT, WarmUpOutcome.RESOLUTION_FAILED, WarmUpOutcome.BUILD_FAILED), fatal)
    }
}
