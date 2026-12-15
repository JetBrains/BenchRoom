package org.jetbrains.research.benchmark.assistant.orchestrator.auth

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.jetbrains.research.benchmark.assistant.common.util.BASIC_AUTH_HEADER
import org.jetbrains.research.benchmark.assistant.common.util.basicAuthHeaderValue
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.UserRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AuthPluginTest {

    private fun ApplicationTestBuilder.setupServer(
        authEnabled: Boolean,
        verifier: TokenVerifier = TokenVerifier { null },
        basicAuthCredentials: List<BasicAuthCredentials> = emptyList(),
    ) {
        application {
            this.install(ContentNegotiation) { json() }
            configureAuth(
                enabled = authEnabled,
                devUserEmail = "dev@localhost",
                verifier = verifier,
                basicAuthCredentials = basicAuthCredentials,
                // No DB in these tests: fabricate a stable principal per email.
                resolveUser = { email -> CallerIdentity.User(id = "uid-" + email, email = email, role = UserRole.USER) },
                resolveScope = { OwnerScope.All },
            )
            routing {
                route("/api") {
                    get("/health/live") { call.respondText("ok") }
                    get("/me") {
                        val id = call.callerIdentity
                        call.respondText(when (id) {
                            is CallerIdentity.User -> id.email
                            is CallerIdentity.Service -> "svc:${id.name}"
                        })
                    }
                }
            }
        }
    }

    private fun serviceCredential(
        serviceName: String = "teamcity",
        username: String = "teamcity",
        password: String = "s3cr3t",
    ) = BasicAuthCredentials.ServiceCredentials(serviceName, username, SecretToken(password))

    @Test
    fun `auth disabled attributes requests to the dev user`() = testApplication {
        setupServer(authEnabled = false)

        val response = client.get("/api/me")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("dev@localhost", response.bodyAsText())
    }

    @Test
    fun `missing token header is rejected`() = testApplication {
        setupServer(authEnabled = true)

        val response = client.get("/api/me")

        assertEquals(HttpStatusCode.Unauthorized, response.status)
        assertTrue(response.bodyAsText().contains(ACCESS_TOKEN_HEADER))
    }

    @Test
    fun `invalid token is rejected`() = testApplication {
        setupServer(authEnabled = true)

        val response = client.get("/api/me") {
            header(ACCESS_TOKEN_HEADER, "expired-token")
        }

        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `valid token attaches the verified email`() = testApplication {
        setupServer(
            authEnabled = true,
            verifier = TokenVerifier { token -> "user@example.com".takeIf { token == "good-token" } },
        )

        val response = client.get("/api/me") {
            header(ACCESS_TOKEN_HEADER, "good-token")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("user@example.com", response.bodyAsText())
    }

    @Test
    fun `health endpoints stay open without a token`() = testApplication {
        setupServer(authEnabled = true)

        val response = client.get("/api/health/live")

        assertEquals(HttpStatusCode.OK, response.status)
    }

    @Test
    fun `non-api paths are not intercepted`() = testApplication {
        setupServer(authEnabled = true)
        application {
            routing {
                get("/other") { call.respondText("open") }
            }
        }

        val response = client.get("/other")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("open", response.bodyAsText())
    }

    @Test
    fun `valid Basic auth attaches service identity`() = testApplication {
        setupServer(authEnabled = true, basicAuthCredentials = listOf(serviceCredential()))

        val response = client.get("/api/me") {
            header(HttpHeaders.Authorization, basicAuthHeaderValue("teamcity", "s3cr3t"))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("svc:teamcity", response.bodyAsText())
    }

    @Test
    fun `Basic auth via the custom header attaches service identity`() = testApplication {
        setupServer(authEnabled = true, basicAuthCredentials = listOf(serviceCredential()))

        val response = client.get("/api/me") {
            header(BASIC_AUTH_HEADER, basicAuthHeaderValue("teamcity", "s3cr3t"))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("svc:teamcity", response.bodyAsText())
    }

    @Test
    fun `Basic auth may attach a regular user identity`() = testApplication {
        setupServer(
            authEnabled = true,
            basicAuthCredentials = listOf(
                BasicAuthCredentials.UserCredentials(
                    username = "dev@localhost",
                    password = SecretToken("smoke-pass"),
                    email = "dev@localhost",
                )
            ),
        )

        val response = client.get("/api/me") {
            header(HttpHeaders.Authorization, basicAuthHeaderValue("dev@localhost", "smoke-pass"))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("dev@localhost", response.bodyAsText())
    }

    @Test
    fun `invalid Basic auth password is rejected`() = testApplication {
        setupServer(authEnabled = true, basicAuthCredentials = listOf(serviceCredential()))

        val response = client.get("/api/me") {
            header(HttpHeaders.Authorization, basicAuthHeaderValue("teamcity", "wrongpassword"))
        }

        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `Basic auth when no credentials are configured is rejected`() = testApplication {
        setupServer(authEnabled = true)

        val response = client.get("/api/me") {
            header(HttpHeaders.Authorization, basicAuthHeaderValue("teamcity", "s3cr3t"))
        }

        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `correct service is matched from multiple credentials`() = testApplication {
        setupServer(
            authEnabled = true,
            basicAuthCredentials = listOf(
                serviceCredential(serviceName = "teamcity", username = "teamcity", password = "tc-pass"),
                serviceCredential(serviceName = "harbor", username = "harbor-bot", password = "hb-pass"),
            ),
        )

        val response = client.get("/api/me") {
            header(HttpHeaders.Authorization, basicAuthHeaderValue("harbor-bot", "hb-pass"))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("svc:harbor", response.bodyAsText())
    }
}
