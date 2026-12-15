package org.jetbrains.research.benchmark.assistant.orchestrator.client

import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HttpResultTest {

    @Test
    fun `isSuccess is true for Success`() {
        assertTrue(HttpResult.Success("ok").isSuccess)
    }

    @Test
    fun `isSuccess is true for NoContent`() {
        // Regression guard for the variant added alongside the claim endpoints —
        // 204 must count as a successful HTTP outcome, otherwise callers like
        // uploadTaskInstances would treat empty-but-OK responses as failures.
        assertTrue(HttpResult.NoContent.isSuccess)
    }

    @Test
    fun `isSuccess is false for NotFound and Error`() {
        assertFalse(HttpResult.NotFound.isSuccess)
        assertFalse(HttpResult.Error(HttpStatusCode.InternalServerError, body = "boom").isSuccess)
    }

    @Test
    fun `bodyOrNull returns the body for Success and null otherwise`() {
        assertEquals("payload", HttpResult.Success("payload").bodyOrNull())
        assertNull(HttpResult.NoContent.bodyOrNull())
        assertNull(HttpResult.NotFound.bodyOrNull())
        assertNull(HttpResult.Error(HttpStatusCode.BadRequest, body = null).bodyOrNull())
    }
}
