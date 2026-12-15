package org.jetbrains.research.benchmark.assistant.orchestrator.api

import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.research.benchmark.assistant.orchestrator.service.OrchestratorService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.PipelineRunService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class HealthEndpointsTest {

    companion object {
        private const val LIVE_PATH = "/api/health/live"
        private const val READY_PATH = "/api/health/ready"
        private const val DB_UNAVAILABLE_REASON = "Database is not reachable: connection refused"
    }

    @Test
    fun `live endpoint returns 200 with status ok`() = testApplication {
        configureTestApp(healthChecker = mockk())

        val response = httpClient().get(LIVE_PATH)

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.body<JsonObject>()
        assertEquals("ok", body["status"]?.jsonPrimitive?.content)
    }

    @Test
    fun `ready endpoint returns 200 with status ok when dependencies are healthy`() = testApplication {
        val healthChecker = mockk<HealthChecker>()
        coEvery { healthChecker.checkReadiness() } returns ReadinessResult.Ready
        configureTestApp(healthChecker = healthChecker)

        val response = httpClient().get(READY_PATH)

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.body<JsonObject>()
        assertEquals("ok", body["status"]?.jsonPrimitive?.content)
        assertFalse("reason" in body)
    }

    @Test
    fun `ready endpoint returns 503 with reason when dependencies are unavailable`() = testApplication {
        val healthChecker = mockk<HealthChecker>()
        coEvery { healthChecker.checkReadiness() } returns ReadinessResult.Unavailable(DB_UNAVAILABLE_REASON)
        configureTestApp(healthChecker = healthChecker)

        val response = httpClient().get(READY_PATH)

        assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
        val body = response.body<JsonObject>()
        assertEquals("unavailable", body["status"]?.jsonPrimitive?.content)
        assertEquals(DB_UNAVAILABLE_REASON, body["reason"]?.jsonPrimitive?.content)
    }

    private fun io.ktor.server.testing.ApplicationTestBuilder.configureTestApp(healthChecker: HealthChecker) {
        application {
            configurePlugins()
            configureEndpoints(
                runService = mockk<PipelineRunService>(),
                orchestratorService = mockk<OrchestratorService>(),
                healthChecker = healthChecker,
            )
        }
    }

    private fun io.ktor.server.testing.ApplicationTestBuilder.httpClient() = createClient {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
    }
}
