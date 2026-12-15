package org.jetbrains.research.benchmark.assistant.orchestrator.api
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.configureAuth
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.UserRole
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.service.*

import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunEnvParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.StartedRun
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.ErrorResponse
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * HTTP-level smoke test for the token-providing path: a real request body goes through Ktor
 * content negotiation into the request DTO, and we assert the `envParameters` the route hands to the
 * (mocked) [OrchestratorService]. This covers the route wiring + request deserialization that the
 * service-level unit tests skip.
 */
class RunEndpointsTokenTest {

    private val tester = CallerIdentity.User(id = "test-user-id", email = "tester@example.com", role = UserRole.USER)

    @Test
    fun `search request deserializes env parameters and forwards them to the service`() = testApplication {
        val service = mockk<OrchestratorService>()
        val envParameters = slot<RunEnvParameters>()
        coEvery { service.startSearch(tester, any(), any(), any(), capture(envParameters), any(), any()) } returns
            ServiceResult.Success(StartedRun("run-1", "col-1", listOf("tc-1")))
        configureTestApp(service)

        val response = httpClient().post("/api/runs/search") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "presetName": "default",
                  "collectionTarget": { "type": "create_new", "collectionTag": "default" },
                  "maxTasksToFind": 5,
                  "envParameters": {
                    "githubToken": "gh-tok",
                    "litellmToken": "sk-lite",
                    "litellmBaseUrl": "https://litellm.test/",
                    "youtrackToken": "yt-tok"
                  }
                }
                """.trimIndent()
            )
        }

        assertEquals(HttpStatusCode.Created, response.status)
        val captured = envParameters.captured
        assertEquals("gh-tok", captured.githubToken.reveal())
        assertEquals("sk-lite", captured.litellmToken.reveal())
        assertEquals("https://litellm.test/", captured.litellmBaseUrl)
        assertEquals("yt-tok", captured.youtrackToken.reveal())
    }

    @Test
    fun `validation request deserializes env parameters and forwards them to the service`() = testApplication {
        val service = mockk<OrchestratorService>()
        val envParameters = slot<RunEnvParameters>()
        coEvery { service.startValidation(tester, any(), any(), any(), capture(envParameters), any(), any()) } returns
            ServiceResult.Success(StartedRun("run-2", "col-1", listOf("tc-2")))
        configureTestApp(service)

        val response = httpClient().post("/api/runs/validation") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                { "presetName": "default", "collectionId": "default", "tasks": { "type": "first_pending", "count": 1 },
                  "envParameters": { "litellmToken": "sk-lite", "litellmBaseUrl": "https://litellm.test/" } }
                """.trimIndent()
            )
        }

        assertEquals(HttpStatusCode.Created, response.status)
        assertEquals("sk-lite", envParameters.captured.litellmToken.reveal())
        assertEquals("https://litellm.test/", envParameters.captured.litellmBaseUrl)
    }

    @Test
    fun `validation request ignores env parameters the orchestrator does not know`() = testApplication {
        val service = mockk<OrchestratorService>()
        val envParameters = slot<RunEnvParameters>()
        coEvery { service.startValidation(tester, any(), any(), any(), capture(envParameters), any(), any()) } returns
            ServiceResult.Success(StartedRun("run-6", "col-1", listOf("tc-6")))
        configureTestApp(service)

        val response = httpClient().post("/api/runs/validation") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                { "presetName": "default", "collectionId": "default", "tasks": { "type": "first_pending", "count": 1 },
                  "envParameters": { "litellmToken": "sk-lite", "removedToken": "old-tok" } }
                """.trimIndent()
            )
        }

        assertEquals(HttpStatusCode.Created, response.status)
        assertEquals("sk-lite", envParameters.captured.litellmToken.reveal())
    }

    @Test
    fun `validation request with an unknown key outside env parameters is rejected`() = testApplication {
        configureTestApp(mockk<OrchestratorService>())

        val response = httpClient().post("/api/runs/validation") {
            contentType(ContentType.Application.Json)
            setBody("""{ "presetName": "default", "collectionId": "default", "tasks": { "type": "first_pending", "count": 1 }, "maxTasks": 1 }""")
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    @Test
    fun `search request without env parameters forwards null for the env fallback`() = testApplication {
        val service = mockk<OrchestratorService>()
        coEvery { service.startSearch(tester, any(), any(), any(), isNull(), any(), any()) } returns
            ServiceResult.Success(StartedRun("run-3", "col-1", listOf("tc-3")))
        configureTestApp(service)

        val response = httpClient().post("/api/runs/search") {
            contentType(ContentType.Application.Json)
            setBody("""{ "presetName": "default", "collectionTarget": { "type": "create_new", "collectionTag": "default" }, "maxTasksToFind": 5 }""")
        }

        // Only the null-envParameters stub is registered, so a 201 already proves null was passed.
        assertEquals(HttpStatusCode.Created, response.status)
        coVerify(exactly = 1) { service.startSearch(tester, any(), any(), any(), isNull(), any(), any()) }
    }

    @Test
    fun `search request forwards smoke mode to the service`() = testApplication {
        val service = mockk<OrchestratorService>()
        coEvery { service.startSearch(tester, any(), any(), any(), any(), any(), true) } returns
            ServiceResult.Success(StartedRun("run-4", "col-1", listOf("tc-4")))
        configureTestApp(service)

        val response = httpClient().post("/api/runs/search") {
            contentType(ContentType.Application.Json)
            setBody(
                """{ "presetName": "default", "collectionTarget": { "type": "create_new", "collectionTag": "smoke-1" }, "maxTasksToFind": 2, "smokeMode": true }"""
            )
        }

        assertEquals(HttpStatusCode.Created, response.status)
        coVerify(exactly = 1) { service.startSearch(tester, any(), any(), any(), any(), any(), true) }
    }

    @Test
    fun `validation request forwards smoke mode to the service`() = testApplication {
        val service = mockk<OrchestratorService>()
        coEvery { service.startValidation(tester, any(), any(), any(), any(), any(), true) } returns
            ServiceResult.Success(StartedRun("run-5", "col-1", listOf("tc-5")))
        configureTestApp(service)

        val response = httpClient().post("/api/runs/validation") {
            contentType(ContentType.Application.Json)
            setBody(
                """{ "presetName": "default", "collectionId": "smoke-1", "tasks": { "type": "first_pending", "count": 2 }, "smokeMode": true }"""
            )
        }

        assertEquals(HttpStatusCode.Created, response.status)
        coVerify(exactly = 1) { service.startValidation(tester, any(), any(), any(), any(), any(), true) }
    }

    @Test
    fun `a failed token check reaches the client with its error code`() = testApplication {
        val service = mockk<OrchestratorService>()
        coEvery { service.startValidation(tester, any(), any(), any(), any(), any(), any()) } returns
            ServiceResult.Error("token expired", ErrorKind.Invalid, ErrorCodes.TOKEN_CHECK_FAILED)
        configureTestApp(service)

        val response = httpClient().post("/api/runs/validation") {
            contentType(ContentType.Application.Json)
            setBody("""{ "presetName": "default", "collectionId": "col-1", "tasks": { "type": "first_pending", "count": 1 } }""")
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertEquals(ErrorResponse("token expired", ErrorCodes.TOKEN_CHECK_FAILED), response.body<ErrorResponse>())
    }

    private fun ApplicationTestBuilder.configureTestApp(service: OrchestratorService) {
        application {
            configurePlugins()
            // Stamps every /api call with the test user's identity (no DB, auth disabled).
            configureAuth(
                enabled = false,
                devUserEmail = tester.email,
                verifier = { null },
                resolveUser = { tester },
                resolveScope = { OwnerScope.All },
            )
            configureEndpoints(
                runService = mockk<PipelineRunService>(),
                orchestratorService = service,
                healthChecker = mockk(),
            )
        }
    }

    private fun ApplicationTestBuilder.httpClient() = createClient {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
    }
}
