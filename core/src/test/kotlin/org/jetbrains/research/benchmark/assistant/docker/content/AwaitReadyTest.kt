package org.jetbrains.research.benchmark.assistant.docker.content

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class AwaitReadyTest {

    @Test
    fun `a stalled probe counts as not ready, and the next probe still runs`() = runBlocking {
        var probes = 0
        val ready = awaitReady(
            probe = { if (++probes == 1) awaitCancellation() else true },
            timeout = 5.seconds,
            pollInterval = 10.milliseconds,
            probeTimeout = 100.milliseconds,
        )

        assertTrue(ready)
        assertTrue(probes == 2, "Expected a second probe after the stalled one, got $probes")
    }

    @Test
    fun `gives up when the marker never appears`() = runBlocking {
        assertFalse(awaitReady(probe = { false }, timeout = 300.milliseconds, pollInterval = 10.milliseconds))
    }
}
