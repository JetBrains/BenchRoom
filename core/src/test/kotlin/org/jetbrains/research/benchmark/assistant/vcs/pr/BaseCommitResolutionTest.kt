package org.jetbrains.research.benchmark.assistant.vcs.pr

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class BaseCommitResolutionTest {
    private val prId = PRIdentifier("owner", "repo", 1)

    @Test
    fun `resolved base is used`() {
        assertEquals("landing-parent", BaseCommitResolution.Resolved("landing-parent").shaOrFallback("reported", prId))
    }

    @Test
    fun `unresolved base keeps the base the platform reports`() {
        assertEquals("reported", BaseCommitResolution.Unresolved("no merge commit").shaOrFallback("reported", prId))
    }
}
