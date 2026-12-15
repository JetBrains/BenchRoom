package org.jetbrains.research.benchmark.assistant.orchestrator.api

import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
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
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.TokenVerifier
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.configureAuth
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.StartedRun
import org.jetbrains.research.benchmark.assistant.common.model.domain.PipelineRunParameters
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.UserRole
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.ErrorResponse
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.StartRunResponse
import org.jetbrains.research.benchmark.assistant.orchestrator.service.ErrorKind
import org.jetbrains.research.benchmark.assistant.orchestrator.service.OrchestratorService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.PipelineRunService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.ServiceResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StartRunEndpointTest {

    private val tester = CallerIdentity.User(id = "test-user-id", email = "tester@example.com", role = UserRole.USER)
    private val service = mockk<OrchestratorService>()

    @Test
    fun `a validation run whose builds partly failed to launch reports them with a message`() = testApplication {
        coEvery { service.startValidation(any(), any(), any(), any(), any(), any(), any()) } returns ServiceResult.Success(
            StartedRun(
                pipelineRunId = "run-1",
                collectionId = "col-1",
                launchedBuildIds = listOf("tc-1"),
                batchIds = listOf("batch-1"),
                failedBatchIds = listOf("batch-2", "batch-3"),
            )
        )
        configureTestApp()

        val response = startValidation()

        assertEquals(HttpStatusCode.Created, response.status)
        val body = response.body<StartRunResponse>()
        assertEquals(listOf("batch-1"), body.batchIds)
        assertEquals(listOf("batch-2", "batch-3"), body.failedBuildConfigIds)
        assertEquals("2 out of 3 builds failed to launch", body.message)
    }

    @Test
    fun `a validation run whose builds all launched has no message`() = testApplication {
        coEvery { service.startValidation(any(), any(), any(), any(), any(), any(), any()) } returns
            ServiceResult.Success(StartedRun("run-1", "col-1", listOf("tc-1"), batchIds = listOf("batch-1")))
        configureTestApp()

        val body = startValidation().body<StartRunResponse>()

        assertNull(body.message)
    }

    @Test
    fun `a TeamCity failure answers 502 with the service's message`() = testApplication {
        coEvery { service.startValidation(any(), any(), any(), any(), any(), any(), any()) } returns
            ServiceResult.Error("All 2 TeamCity validation builds failed to launch", ErrorKind.ExternalFailure)
        configureTestApp()

        val response = startValidation()

        assertEquals(HttpStatusCode.BadGateway, response.status)
        assertEquals("All 2 TeamCity validation builds failed to launch", response.body<ErrorResponse>().error)
    }

    @Test
    fun `a validation run without tasks takes as many pending ones as there are`() = testApplication {
        val params = slot<PipelineRunParameters>()
        coEvery { service.startValidation(any(), any(), capture(params), any(), any(), any(), any()) } returns
            ServiceResult.Success(StartedRun("run-1", "col-1", listOf("tc-1"), batchIds = listOf("batch-1")))
        configureTestApp()

        startValidation()

        assertEquals(ValidationParameters(maxTasksToValidate = null, maxParallelTeamCityBuilds = null), params.captured.validationParameters)
    }

    @Test
    fun `a validation run over the first pending tasks is started with their count`() = testApplication {
        val params = slot<PipelineRunParameters>()
        coEvery { service.startValidation(any(), any(), capture(params), any(), any(), any(), any()) } returns
            ServiceResult.Success(StartedRun("run-1", "col-1", listOf("tc-1"), batchIds = listOf("batch-1")))
        configureTestApp()

        val response = startValidation(""""tasks": { "type": "first_pending", "count": 10 }""")

        assertEquals(HttpStatusCode.Created, response.status)
        assertEquals(ValidationParameters(maxTasksToValidate = 10, maxParallelTeamCityBuilds = null), params.captured.validationParameters)
    }

    @Test
    fun `a validation run over chosen tasks is started with them, once each, and answers 201`() = testApplication {
        val params = slot<PipelineRunParameters>()
        coEvery { service.startValidation(any(), any(), capture(params), any(), any(), any(), any()) } returns
            ServiceResult.Success(
                StartedRun("run-1", "col-1", listOf("tc-1"), batchIds = listOf("batch-1"), skipMessage = "1 of the 2 chosen tasks were skipped"),
            )
        configureTestApp()

        val response = startValidationOf("task-1", "task-2", "task-1")

        assertEquals(HttpStatusCode.Created, response.status)
        assertEquals(
            ValidationParameters(maxTasksToValidate = 2, maxParallelTeamCityBuilds = null, chosenTaskInstanceIds = listOf("task-1", "task-2")),
            params.captured.validationParameters,
        )
        val body = response.body<StartRunResponse>()
        assertEquals("run-1", body.pipelineRunId)
        assertEquals("1 of the 2 chosen tasks were skipped", body.message)
    }

    @Test
    fun `no task left to validate answers 409 with the service's message`() = testApplication {
        coEvery { service.startValidation(any(), any(), any(), any(), any(), any(), any()) } returns
            ServiceResult.Error("None of the 1 chosen tasks is waiting for validation any more", ErrorKind.Conflict)
        configureTestApp()

        val response = startValidationOf("task-1")

        assertEquals(HttpStatusCode.Conflict, response.status)
        assertEquals("None of the 1 chosen tasks is waiting for validation any more", response.body<ErrorResponse>().error)
    }

    @Test
    fun `a chosen task the dataset does not hold answers 400`() = testApplication {
        coEvery { service.startValidation(any(), any(), any(), any(), any(), any(), any()) } returns
            ServiceResult.Error("1 of the chosen tasks are not in dataset 'my-tag': elsewhere", ErrorKind.Invalid)
        configureTestApp()

        val response = startValidationOf("elsewhere")

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertEquals("1 of the chosen tasks are not in dataset 'my-tag': elsewhere", response.body<ErrorResponse>().error)
    }

    // Ignoring it would validate every pending task instead of the count the caller meant.
    @Test
    fun `a request still giving maxTasksToValidate is refused`() = testApplication {
        configureTestApp()

        val response = startValidation(""""maxTasksToValidate": 10""")

        assertEquals(HttpStatusCode.BadRequest, response.status)
        coVerify(exactly = 0) { service.startValidation(any(), any(), any(), any(), any(), any(), any()) }
    }

    private suspend fun ApplicationTestBuilder.startValidationOf(vararg taskInstanceIds: String): HttpResponse {
        val ids = taskInstanceIds.joinToString { "\"$it\"" }
        return startValidation(""""tasks": { "type": "chosen", "taskInstanceIds": [$ids] }""")
    }

    private suspend fun ApplicationTestBuilder.startValidation(vararg fields: String) = httpClient().post("/api/runs/validation") {
        contentType(ContentType.Application.Json)
        setBody("""{ "presetName": "default", "collectionId": "col-1"${fields.joinToString("") { ", $it" }} }""")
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
            configureEndpoints(
                runService = mockk<PipelineRunService>(),
                orchestratorService = service,
                healthChecker = mockk(),
            )
        }
    }

    private fun ApplicationTestBuilder.httpClient() = createClient {
        install(ContentNegotiation) { json() }
    }
}
