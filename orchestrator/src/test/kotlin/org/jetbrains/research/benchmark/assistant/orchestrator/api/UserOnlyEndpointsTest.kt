package org.jetbrains.research.benchmark.assistant.orchestrator.api

import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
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
import org.jetbrains.research.benchmark.assistant.common.util.basicAuthHeaderValue
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.*
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import org.jetbrains.research.benchmark.assistant.orchestrator.service.ErrorKind
import org.jetbrains.research.benchmark.assistant.orchestrator.service.ServiceResult
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.StartedRun
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.UserRole
import org.jetbrains.research.benchmark.assistant.orchestrator.service.OrchestratorService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.PipelineRunService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Ordinary service accounts cannot create owned data. Basic Auth credentials may also resolve to
 * a regular user, which has the same route access as a Google-authenticated user.
 */
class UserOnlyEndpointsTest {

    @Test
    fun `TeamCity service can update its build status`() = testApplication {
        val orchestratorService = mockk<OrchestratorService>(relaxed = true)
        coEvery {
            orchestratorService.updateBuildState("build-1", BuildState.RUNNING, null, any())
        } returns true
        configureTestApp(orchestratorService = orchestratorService)

        val response = client.put("/api/builds/build-1/status") {
            basicAuth()
            contentType(ContentType.Application.Json)
            setBody("""{ "status": "RUNNING" }""")
        }

        assertEquals(HttpStatusCode.OK, response.status)
    }

    @Test
    fun `ordinary user cannot update a TeamCity build status`() = testApplication {
        configureTestApp(basicAuthCredentials = listOf(smokeUserBasicCredentials()))

        val response = client.put("/api/builds/build-1/status") {
            basicAuth(SMOKE_USER, SMOKE_PASSWORD)
            contentType(ContentType.Application.Json)
            setBody("""{ "status": "RUNNING" }""")
        }

        assertEquals(HttpStatusCode.Forbidden, response.status)
    }

    @Test
    fun `non-TeamCity service cannot update a TeamCity build status`() = testApplication {
        configureTestApp(
            basicAuthCredentials = listOf(
                BasicAuthCredentials.ServiceCredentials(
                    serviceName = "other-service",
                    username = "other-service",
                    password = SecretToken("other-secret"),
                ),
            ),
        )

        val response = client.put("/api/builds/build-1/status") {
            basicAuth("other-service", "other-secret")
            contentType(ContentType.Application.Json)
            setBody("""{ "status": "RUNNING" }""")
        }

        assertEquals(HttpStatusCode.Forbidden, response.status)
    }

    @Test
    fun `Basic auth user can start a run`() = testApplication {
        val orchestratorService = mockk<OrchestratorService>(relaxed = true)
        coEvery { orchestratorService.startSearch(any(), any(), any(), any(), any(), any(), any()) } returns
            ServiceResult.Success(StartedRun("run-1", "collection-1", listOf("build-1")))
        configureTestApp(
            orchestratorService = orchestratorService,
            basicAuthCredentials = listOf(smokeUserBasicCredentials()),
        )

        val response = client.post("/api/runs/search") {
            basicAuth(SMOKE_USER, SMOKE_PASSWORD)
            contentType(ContentType.Application.Json)
            setBody("""{ "presetName": "default", "collectionTarget": { "type": "create_new", "collectionTag": "smoke-1" }, "maxTasksToFind": 1 }""")
        }

        assertEquals(HttpStatusCode.Created, response.status)
    }

    @Test
    fun `Basic auth user passes the collection user guard`() = testApplication {
        val orchestratorService = mockk<OrchestratorService>(relaxed = true)
        coEvery { orchestratorService.createCollection(any(), any()) } returns ServiceResult.Error("expected", ErrorKind.Invalid)
        configureTestApp(
            orchestratorService = orchestratorService,
            basicAuthCredentials = listOf(smokeUserBasicCredentials()),
        )

        val response = client.post("/api/collections") {
            basicAuth(SMOKE_USER, SMOKE_PASSWORD)
            contentType(ContentType.Application.Json)
            setBody("""{ "tag": "svc-tag" }""")
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    @Test
    fun `service account cannot start a run`() = testApplication {
        configureTestApp()

        val response = client.post("/api/runs/search") {
            basicAuth()
            contentType(ContentType.Application.Json)
            setBody("""{ "presetName": "default", "collectionTarget": { "type": "create_new", "collectionTag": "default" }, "maxTasksToFind": 5 }""")
        }

        assertEquals(HttpStatusCode.Forbidden, response.status)
        assertTrue(response.bodyAsText().contains("Service accounts cannot access this endpoint"), response.bodyAsText())
    }

    @Test
    fun `service account cannot start a validation run`() = testApplication {
        configureTestApp()

        val response = client.post("/api/runs/validation") {
            basicAuth()
            contentType(ContentType.Application.Json)
            setBody("""{ "presetName": "default", "collectionId": "col-1", "tasks": { "type": "chosen", "taskInstanceIds": ["task-1"] } }""")
        }

        assertEquals(HttpStatusCode.Forbidden, response.status)
    }

    @Test
    fun `service account cannot create a collection`() = testApplication {
        configureTestApp()

        val response = client.post("/api/collections") {
            basicAuth()
            contentType(ContentType.Application.Json)
            setBody("""{ "tag": "svc-tag" }""")
        }

        assertEquals(HttpStatusCode.Forbidden, response.status)
        assertTrue(response.bodyAsText().contains("Service accounts cannot access this endpoint"), response.bodyAsText())
    }

    @Test
    fun `service account cannot update a collection tag`() = testApplication {
        configureTestApp()

        val response = client.put("/api/collections/collection-1") {
            basicAuth()
            contentType(ContentType.Application.Json)
            setBody("""{ "newTag": "renamed" }""")
        }

        assertEquals(HttpStatusCode.Forbidden, response.status)
        assertTrue(response.bodyAsText().contains("Service accounts cannot access this endpoint"), response.bodyAsText())
    }

    @Test
    fun `service account reads the config a run was started with`() = testApplication {
        // The TeamCity pipeline loads its run's config through this endpoint with its service account.
        val orchestratorService = mockk<OrchestratorService>(relaxed = true)
        coEvery {
            orchestratorService.getConfigByPipelineRunId("run-1", any())
        } returns ServiceResult.Error("Run 'run-1' not found", ErrorKind.NotFound)
        configureTestApp(orchestratorService = orchestratorService)

        val response = client.get("/api/runs/run-1/config") { basicAuth() }

        assertEquals(HttpStatusCode.NotFound, response.status)
    }

    @Test
    fun `service account still reads presets`() = testApplication {
        configureTestApp()

        val response = client.get("/api/presets") { basicAuth() }

        assertEquals(HttpStatusCode.OK, response.status)
    }

    private fun HttpRequestBuilder.basicAuth(
        username: String = SERVICE_USER,
        password: String = SERVICE_PASSWORD,
    ) = header(HttpHeaders.Authorization, basicAuthHeaderValue(username, password))

    /**
     * The real service over relaxed repositories: these tests are about which callers the routes let
     * through, and a mocked service would answer the guard instead of the code under test.
     */
    private fun ApplicationTestBuilder.configureTestApp(
        orchestratorService: OrchestratorService = orchestratorService(),
        basicAuthCredentials: List<BasicAuthCredentials> = listOf(teamcityServiceBasicCredentials()),
    ) {
        application {
            configurePlugins()
            configureAuth(
                enabled = true,
                devUserEmail = "dev@localhost",
                verifier = TokenVerifier { null },
                basicAuthCredentials = basicAuthCredentials,
                resolveUser = { email -> CallerIdentity.User(id = "uid-$email", email = email, role = UserRole.USER) },
                // Service accounts see everything; the policy itself is covered by OwnershipTest.
                resolveScope = { OwnerScope.All },
            )
            configureEndpoints(
                runService = PipelineRunService(mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true)),
                orchestratorService = orchestratorService,
                healthChecker = mockk(),
            )
        }
    }

    private fun orchestratorService() = OrchestratorService(
        runRepo = mockk(relaxed = true),
        batchRepo = mockk(relaxed = true),
        buildRepo = mockk(relaxed = true),
        collectionRepo = mockk(relaxed = true),
        configRepo = mockk(relaxed = true),
        taskInstanceRepo = mockk(relaxed = true),
        executionValidationMemoryRepo = mockk(relaxed = true),
        teamCityClient = mockk(relaxed = true),
    )

    private fun smokeUserBasicCredentials() = BasicAuthCredentials.UserCredentials(
        username = SMOKE_USER,
        password = SecretToken(SMOKE_PASSWORD),
        email = "dev@localhost",
    )

    private fun teamcityServiceBasicCredentials() = BasicAuthCredentials.ServiceCredentials(
        serviceName = "teamcity",
        username = SERVICE_USER,
        password = SecretToken(SERVICE_PASSWORD),
    )

    private companion object {
        const val SERVICE_USER = "teamcity"
        const val SERVICE_PASSWORD = "s3cr3t"
        const val SMOKE_USER = "dev@localhost"
        const val SMOKE_PASSWORD = "smoke-secret"
    }
}
