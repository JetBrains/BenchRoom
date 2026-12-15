package org.jetbrains.research.benchmark.assistant.docker.content

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.docker.content.bake.BakeFailedException
import org.jetbrains.research.benchmark.assistant.docker.imagesave.ImageRejectedException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BakeOutcomeTest {

    @Test
    fun `a bake step's failure is a failed bake with its reason`() = runBlocking {
        assertEquals(BakeResult.Failed("remove-paths failed"), bakeOutcome { throw BakeFailedException("remove-paths failed") })
    }

    @Test
    fun `a rejected image is a failed bake with its reason`() = runBlocking {
        assertEquals(BakeResult.Failed("carries credentials"), bakeOutcome { throw ImageRejectedException("carries credentials") })
    }

    @Test
    fun `a failed check is not a failed bake`() {
        assertFailsWith<IllegalStateException> { runBlocking { bakeOutcome { error("beforeWarmUp did not run") } } }
    }

    @Test
    fun `a cancellation is not a failed bake`() {
        assertFailsWith<CancellationException> { runBlocking { bakeOutcome { throw CancellationException("stopped") } } }
    }

    @Test
    fun `a finished bake is returned as it is`() = runBlocking {
        assertEquals(BakeResult.Baked("registry/image:tag"), bakeOutcome { BakeResult.Baked("registry/image:tag") })
    }
}
