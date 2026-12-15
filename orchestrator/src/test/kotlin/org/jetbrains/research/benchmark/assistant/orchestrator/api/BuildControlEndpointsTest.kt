package org.jetbrains.research.benchmark.assistant.orchestrator.api

import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.mockk
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.TokenVerifier
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.configureAuth
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.UserRole
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.StoppedBuildsResponse
import org.jetbrains.research.benchmark.assistant.orchestrator.service.BuildControlService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.ErrorKind
import org.jetbrains.research.benchmark.assistant.orchestrator.service.ServiceResult
import kotlin.test.Test
import kotlin.test.assertEquals

class BuildControlEndpointsTest {

    private val tester = CallerIdentity.User(id = "test-user-id", email = "tester@example.com", role = UserRole.USER)
    private val buildControl = mockk<BuildControlService>()

    @Test
    fun `stopping a build that does not exist answers 404`() = testApplication {
        coEvery { buildControl.stopBuild("missing", any(), any()) } returns
            ServiceResult.Error("Build 'missing' not found", ErrorKind.NotFound)
        configureTestApp()

        val response = httpClient().post("/api/builds/missing/stop")

        assertEquals(HttpStatusCode.NotFound, response.status)
    }

    @Test
    fun `stopping a build that has already ended answers 409`() = testApplication {
        coEvery { buildControl.stopBuild("ended", any(), any()) } returns
            ServiceResult.Error("Build 'ended' has already ended", ErrorKind.Conflict)
        configureTestApp()

        val response = httpClient().post("/api/builds/ended/stop")

        assertEquals(HttpStatusCode.Conflict, response.status)
    }

    @Test
    fun `pausing a dataset passes its id to the service`() = testApplication {
        coEvery { buildControl.pauseCollection("col-1", any(), tester.email) } returns ServiceResult.Success(2)
        configureTestApp()

        val response = httpClient().post("/api/collections/col-1/pause")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(StoppedBuildsResponse(2), response.body<StoppedBuildsResponse>())
    }

    private fun ApplicationTestBuilder.configureTestApp() {
        application {
            configurePlugins()
            configureAuth(
                enabled = false,
                devUserEmail = tester.email,
                verifier = TokenVerifier { null },
                resolveUser = { tester },
                resolveScope = { OwnerScope.All },
            )
            configureBuildControlEndpoints(buildControl)
        }
    }

    private fun ApplicationTestBuilder.httpClient() = createClient {
        install(ContentNegotiation) { json() }
    }
}
