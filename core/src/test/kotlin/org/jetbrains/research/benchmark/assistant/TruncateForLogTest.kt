package org.jetbrains.research.benchmark.assistant

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TruncateForLogTest {

    @Test
    fun `short output is logged unchanged`() {
        val output = """{"status":"Completed","output":"uses -D properties"}"""
        assertEquals(output, truncateForLog(output))
    }

    @Test
    fun `long output keeps its start and end`() {
        val output = "start" + "x".repeat(10_000) + "end"
        val truncated = truncateForLog(output)
        assertTrue(truncated.startsWith("start") && truncated.endsWith("end"))
        assertTrue("[... 2008 characters omitted ...]" in truncated)
        assertEquals(8_000 + "\n[... 2008 characters omitted ...]\n".length, truncated.length)
    }
}
