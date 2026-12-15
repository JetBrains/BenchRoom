package org.jetbrains.research.benchmark.assistant.agent.micro.judge.testoutputclassifier

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TruncateTestOutputTest {

    @Test
    fun `short output is unchanged`() {
        assertEquals("ok", truncateTestOutput("ok"))
    }

    @Test
    fun `long output keeps start and end`() {
        val output = "BUILD START\n" + "x".repeat(1_000_000) + "\nExecuted 1 out of 1 test: 1 fails locally."
        val truncated = truncateTestOutput(output)
        assertTrue(truncated.length < 410_000)
        assertTrue(truncated.startsWith("BUILD START"))
        assertTrue(truncated.endsWith("1 fails locally."))
        assertTrue("characters omitted" in truncated)
    }
}
