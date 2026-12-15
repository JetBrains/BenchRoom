package org.jetbrains.research.benchmark.assistant.orchestrator.api

import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.slot
import org.jetbrains.research.benchmark.assistant.common.util.basicAuthHeaderValue
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.BasicAuthCredentials
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.TEAMCITY_WEBHOOK_SERVICE
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.TokenVerifier
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.configureAuth
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.UserRole
import org.jetbrains.research.benchmark.assistant.orchestrator.service.BuildControlService
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.TeamCityWebhookEvent
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class TeamCityWebhookEndpointTest {

    private val received = slot<TeamCityWebhookEvent>()
    private val buildControl = mockk<BuildControlService> {
        coEvery { handleWebhook(capture(received), any()) } returns BuildControlService.WebhookOutcome.APPLIED
    }

    @Test
    fun `a webhook with the teamcity-webhook login in the Authorization header is applied`() = testApplication {
        configureTestApp()

        val response = client.post("/api/webhooks/teamcity") {
            header(HttpHeaders.Authorization, basicAuthHeaderValue(WEBHOOK_USER, WEBHOOK_PASSWORD))
            contentType(ContentType.Application.Json)
            setBody(FULL_PAYLOAD)
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("BUILD_INTERRUPTED", received.captured.eventType)
        assertEquals(4242L, received.captured.payload?.id)
    }

    @Test
    fun `a secret in the URL is not accepted`() = testApplication {
        configureTestApp()

        val response = client.post("/api/webhooks/teamcity?token=$WEBHOOK_PASSWORD") {
            setBody(FULL_PAYLOAD)
        }

        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `a webhook with a wrong password is rejected`() = testApplication {
        configureTestApp()

        val response = client.post("/api/webhooks/teamcity") {
            header(HttpHeaders.Authorization, basicAuthHeaderValue(WEBHOOK_USER, "wrong"))
            setBody(FULL_PAYLOAD)
        }

        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `another service cannot post webhooks`() = testApplication {
        configureTestApp()

        val response = client.post("/api/webhooks/teamcity") {
            header(HttpHeaders.Authorization, basicAuthHeaderValue(WORKER_USER, WORKER_PASSWORD))
            setBody(FULL_PAYLOAD)
        }

        assertEquals(HttpStatusCode.Forbidden, response.status)
    }

    @Test
    fun `a webhook without credentials is rejected`() = testApplication {
        configureTestApp()

        val response = client.post("/api/webhooks/teamcity") {
            setBody(FULL_PAYLOAD)
        }

        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `a body that is not a webhook event is a bad request`() = testApplication {
        configureTestApp()

        val response = client.post("/api/webhooks/teamcity") {
            header(HttpHeaders.Authorization, basicAuthHeaderValue(WEBHOOK_USER, WEBHOOK_PASSWORD))
            setBody("""{"payload": {}}""")
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertContains(response.bodyAsText(), "Not a TeamCity webhook payload")
    }

    private fun ApplicationTestBuilder.configureTestApp() {
        application {
            configurePlugins()
            configureAuth(
                enabled = true,
                devUserEmail = "dev@localhost",
                verifier = TokenVerifier { null },
                basicAuthCredentials = listOf(
                    BasicAuthCredentials.ServiceCredentials(TEAMCITY_WEBHOOK_SERVICE, WEBHOOK_USER, SecretToken(WEBHOOK_PASSWORD)),
                    BasicAuthCredentials.ServiceCredentials("teamcity", WORKER_USER, SecretToken(WORKER_PASSWORD)),
                ),
                resolveUser = { email -> CallerIdentity.User(id = "uid-$email", email = email, role = UserRole.USER) },
                resolveScope = { OwnerScope.All },
            )
            configureBuildControlEndpoints(buildControl)
        }
    }

    private companion object {
        const val WEBHOOK_USER = "teamcity-webhook"
        const val WEBHOOK_PASSWORD = "webhook-secret"
        const val WORKER_USER = "teamcity"
        const val WORKER_PASSWORD = "worker-secret"

        // Representative BUILD_INTERRUPTED body: the full build object, mostly fields we ignore.
        val FULL_PAYLOAD = """
            {
              "eventType": "BUILD_INTERRUPTED",
              "payload": {
                "id": 4242,
                "buildTypeId": "Example_Build",
                "number": "1187",
                "status": "UNKNOWN",
                "state": "finished",
                "branchName": "main",
                "href": "/app/rest/builds/id:4242",
                "webUrl": "https://teamcity.example/viewLog.html?buildId=4242",
                "statusText": "Canceled",
                "canceledInfo": { "user": { "username": "build-user", "name": "Build User" }, "timestamp": "20261014T120000+0000", "text": "not needed" },
                "properties": { "count": 1, "property": [ { "name": "run_type", "value": "validation" } ] },
                "agent": { "id": 7, "name": "linux-agent-7" }
              }
            }
        """.trimIndent()
    }
}
