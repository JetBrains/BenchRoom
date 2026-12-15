package org.jetbrains.research.benchmark.assistant.orchestrator.api

import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.research.benchmark.assistant.common.model.domain.PipelineRunParameters
import org.jetbrains.research.benchmark.assistant.common.model.domain.SearchParameters
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RunType
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.arrangeTaskStatus
import org.jetbrains.research.benchmark.assistant.orchestrator.testCollection
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.configureAuth
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.CollectionRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.ConfigRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.Page
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.PipelineRunRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.TaskInstanceRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.UserRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.service.OrchestratorService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.PipelineRunService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.SharedPoolVisibilityPolicy
import org.jetbrains.research.benchmark.assistant.orchestrator.service.VisibilityPolicy
import org.jetbrains.research.benchmark.assistant.orchestrator.testCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.createPresetFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/** The list routes cap themselves, so what an un-parameterised GET returns is the contract. */
class TaskInstanceListPaginationTest {

    private lateinit var policy: VisibilityPolicy
    private lateinit var tester: CallerIdentity.User
    private lateinit var configRepo: ConfigRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var taskInstanceRepo: TaskInstanceRepository
    private lateinit var runService: PipelineRunService
    private lateinit var orchestratorService: OrchestratorService

    companion object {
        private const val SEEDED = Page.DEFAULT_LIMIT + 25
        private val CREATED_AT = Instant.parse("2024-01-01T00:00:00Z")

        @JvmStatic
        @BeforeAll
        fun setUpDatabase() {
            Database.connect(SingleConnectionDataSource())
        }
    }

    @BeforeEach
    fun setUp() {
        resetDatabase()
        val userRepo = UserRepository(Dispatchers.IO)
        policy = SharedPoolVisibilityPolicy(userRepo, SHARED_OWNER_EMAIL)
        tester = runBlocking { testCaller(userRepo) }
        configRepo = ConfigRepository(Dispatchers.IO)
        collectionRepo = CollectionRepository(Dispatchers.IO)
        taskInstanceRepo = TaskInstanceRepository(Dispatchers.IO)
        runService = PipelineRunService(mockk(relaxed = true), mockk(relaxed = true), taskInstanceRepo)
        orchestratorService = mockk()
    }

    @Test
    fun `an un-parameterised collection GET returns one page, not the whole collection`() = testApplication {
        val id = seed()
        configureTestApp()

        val response = httpClient().get("/api/task-instances/collection/$id")

        assertEquals(Page.DEFAULT_LIMIT, ids(response).size)
    }

    @Test
    fun `the total is reported so a caller can tell a full page from the end`() = testApplication {
        val id = seed()
        configureTestApp()

        val response = httpClient().get("/api/task-instances/collection/$id")

        assertEquals(SEEDED.toString(), response.headers["X-Total-Count"])
    }

    @Test
    fun `paging through covers every instance exactly once`() = testApplication {
        val id = seed()
        configureTestApp()

        val seen = mutableListOf<String>()
        var offset = 0
        while (true) {
            val page = ids(httpClient().get("/api/task-instances/collection/$id?limit=40&offset=$offset"))
            if (page.isEmpty()) break
            seen += page
            offset += 40
        }

        assertEquals(SEEDED, seen.size)
        assertEquals(SEEDED, seen.toSet().size, "paging returned the same instance twice")
        assertEquals(seen.sorted(), seen, "pages are not in a stable order")
    }

    @Test
    fun `limit is capped so a caller cannot ask for the whole collection`() = testApplication {
        val id = seed()
        configureTestApp()

        val response = httpClient().get("/api/task-instances/collection/$id?limit=100000")

        assertTrue(ids(response).size <= Page.MAX_LIMIT)
    }

    @Test
    fun `an offset past the end is an empty page, not an error`() = testApplication {
        val id = seed()
        configureTestApp()

        val response = httpClient().get("/api/task-instances/collection/$id?offset=100000")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(0, ids(response).size)
    }

    @Test
    fun `paging combines with the status filter`() = testApplication {
        val id = seed()
        configureTestApp()

        val response = httpClient().get("/api/task-instances/collection/$id?status=SUCCESS&limit=10")

        assertEquals(0, ids(response).size)
        assertEquals("0", response.headers["X-Total-Count"])
    }

    @Test
    fun `validation candidates are summaries of the pending tasks a new run may take, and the total counts them`() = testApplication {
        val id = seed()
        val heldByAnotherRun = taskInstanceRepo.findPendingIds(id, limit = 30)
        taskInstanceRepo.assignBatchesAndBuilds(listOf(heldByAnotherRun to "batch-of-another-run"), emptyList())
        arrangeTaskStatus(id, "task-%04d".format(SEEDED), TaskStatus.SUCCESS)
        configureTestApp()

        val response = httpClient().get("/api/task-instances/collection/$id/validation-candidates?limit=${Page.MAX_LIMIT}")

        val candidates = SEEDED - heldByAnotherRun.size - 1
        assertEquals(candidates, ids(response).size)
        assertEquals(candidates.toString(), response.headers["X-Total-Count"])
        assertEquals(HttpStatusCode.BadRequest, httpClient().get("/api/task-instances/collection/$id/validation-candidates?offset=-1").status)
    }

    @Test
    fun `nonsense paging parameters are rejected`() = testApplication {
        val id = seed()
        configureTestApp()

        assertEquals(HttpStatusCode.BadRequest, httpClient().get("/api/task-instances/collection/$id?limit=abc").status)
        assertEquals(HttpStatusCode.BadRequest, httpClient().get("/api/task-instances/collection/$id?offset=-1").status)
    }

    @Test
    fun `the batch route pages the same way`() = testApplication {
        val id = seed()
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(taskInstanceRepo.findPendingIds(id, SEEDED) to "batch-1"),
            buildAssignments = emptyList(),
        )
        configureTestApp()

        val response = httpClient().get("/api/task-instances/batch/batch-1")

        assertEquals(Page.DEFAULT_LIMIT, ids(response).size)
        assertEquals(SEEDED.toString(), response.headers["X-Total-Count"])
    }

    @Test
    fun `summary routes return only table fields and retain paging filters and full task APIs`() = testApplication {
        val id = seed()
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(taskInstanceRepo.findPendingIds(id, SEEDED) to "batch-1"),
            buildAssignments = emptyList(),
        )
        configureTestApp()
        for (path in listOf("collection/$id", "batch/batch-1")) {
            val response = httpClient().get("/api/task-instances/$path/summaries?limit=10&offset=5")
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(SEEDED.toString(), response.headers["X-Total-Count"])
            val rows = Json.parseToJsonElement(response.bodyAsText()).jsonArray
            assertEquals(10, rows.size)
            assertEquals("task-0006", rows.first().jsonObject.getValue("instance_id").jsonPrimitive.content)
            rows.forEach { row ->
                assertEquals(setOf("instance_id", "repo", "change_id", "is_commit", "status"), row.jsonObject.keys)
            }
            assertEquals(0, ids(httpClient().get("/api/task-instances/$path/summaries?status=SUCCESS")).size)
            assertEquals(HttpStatusCode.BadRequest, httpClient().get("/api/task-instances/$path/summaries?offset=-1").status)
            assertEquals(Page.DEFAULT_LIMIT, ids(httpClient().get("/api/task-instances/$path/summaries")).size)
            val full = Json.parseToJsonElement(httpClient().get("/api/task-instances/$path?limit=1").bodyAsText()).jsonArray
            assertTrue("patch" in full.first().jsonObject, "Full task APIs must retain their content")
        }
    }

    @Test
    fun `the search run routes list only the tasks that run found, not its whole dataset`() = testApplication {
        val id = seed()
        val runId = createSearchRun(id)
        taskInstanceRepo.saveAll(id, listOf(taskItem("found-0001"), taskItem("found-0002")), searchRunId = runId)
        configureTestApp()

        val response = httpClient().get("/api/task-instances/search-run/$runId/summaries")
        val stats = Json.parseToJsonElement(httpClient().get("/api/task-instances/search-run/$runId/stats").bodyAsText())

        assertEquals(listOf("found-0001", "found-0002"), ids(response))
        assertEquals("2", response.headers["X-Total-Count"])
        assertEquals("2", stats.jsonObject.getValue("total").jsonPrimitive.content)
    }

    @Test
    fun `an un-parameterised search run summaries GET returns one page, with the total the run found`() = testApplication {
        val runId = seedFoundTasks(seed())
        configureTestApp()

        val response = httpClient().get("/api/task-instances/search-run/$runId/summaries")

        assertEquals(Page.DEFAULT_LIMIT, ids(response).size)
        assertEquals(SEEDED.toString(), response.headers["X-Total-Count"])
    }

    @Test
    fun `paging through a search run's summaries covers every task it found exactly once`() = testApplication {
        val runId = seedFoundTasks(seed())
        configureTestApp()

        val seen = mutableListOf<String>()
        var offset = 0
        while (true) {
            val page = ids(httpClient().get("/api/task-instances/search-run/$runId/summaries?limit=40&offset=$offset"))
            if (page.isEmpty()) break
            seen += page
            offset += 40
        }

        assertEquals(foundIds(), seen)
    }

    @Test
    fun `a search run's summaries page combines with the status filter`() = testApplication {
        val id = seed()
        val runId = seedFoundTasks(id)
        listOf("task-0001", "found-0001", "found-0002").forEach { arrangeTaskStatus(id, it, TaskStatus.SUCCESS) }
        configureTestApp()

        val response = httpClient().get("/api/task-instances/search-run/$runId/summaries?status=SUCCESS&limit=1")

        assertEquals(listOf("found-0001"), ids(response))
        assertEquals("2", response.headers["X-Total-Count"])
    }

    @Test
    fun `nonsense paging parameters on the search run summaries route are rejected`() = testApplication {
        val runId = seedFoundTasks(seed())
        configureTestApp()

        assertEquals(HttpStatusCode.BadRequest, httpClient().get("/api/task-instances/search-run/$runId/summaries?limit=abc").status)
        assertEquals(HttpStatusCode.BadRequest, httpClient().get("/api/task-instances/search-run/$runId/summaries?offset=-1").status)
    }

    @Test
    fun `a search run's stats count every task it found, not one page`() = testApplication {
        val runId = seedFoundTasks(seed())
        configureTestApp()

        val stats = Json.parseToJsonElement(httpClient().get("/api/task-instances/search-run/$runId/stats").bodyAsText())

        assertEquals(SEEDED.toString(), stats.jsonObject.getValue("total").jsonPrimitive.content)
    }

    @Test
    fun `summary routes do not expose tasks outside the callers collection scope`() = testApplication {
        val id = seed()
        val other = testCaller(UserRepository(Dispatchers.IO), email = "other@example.com")
        val collection = collectionRepo.testCollection("private", other)
        taskInstanceRepo.saveAll(collection.id, listOf(taskItem("private-task-0001")))
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(taskInstanceRepo.findPendingIds(collection.id, 1) to "private-batch"),
            buildAssignments = emptyList(),
        )
        configureTestApp()
        assertEquals(0, ids(httpClient().get("/api/task-instances/batch/private-batch/summaries")).size)
        assertEquals(0, ids(httpClient().get("/api/task-instances/collection/${collection.id}/summaries")).size)
        assertEquals(10, ids(httpClient().get("/api/task-instances/collection/$id/summaries?limit=10")).size)
    }

    private suspend fun ids(response: HttpResponse): List<String> {
        assertEquals(HttpStatusCode.OK, response.status)
        return Json.parseToJsonElement(response.bodyAsText()).jsonArray
            .map { it.jsonObject.getValue("instance_id").jsonPrimitive.content }
    }

    private suspend fun seed(): String {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = "cfg"), ownerId = tester.id, ownerEmail = tester.email)
        val collection = collectionRepo.testCollection("tag", tester)
        taskInstanceRepo.saveAll(collection.id, (1..SEEDED).map { taskItem("task-%04d".format(it)) })
        return collection.id
    }

    /** A search run that found [SEEDED] tasks of [collectionId], next to the [SEEDED] it did not find. */
    private suspend fun seedFoundTasks(collectionId: String): String {
        val runId = createSearchRun(collectionId)
        taskInstanceRepo.saveAll(collectionId, foundIds().map { taskItem(it) }, searchRunId = runId)
        return runId
    }

    private fun foundIds() = (1..SEEDED).map { "found-%04d".format(it) }

    private suspend fun createSearchRun(collectionId: String): String = PipelineRunRepository(Dispatchers.IO).createNewRun(
        params = PipelineRunParameters(presetName = "cfg", searchParameters = SearchParameters(maxTasksToFind = 10), validationParameters = null),
        collectionId = collectionId,
        configId = configRepo.findPresetByName("cfg", OwnerScope.All)!!.id,
        runType = RunType.SEARCH,
        ownerId = tester.id,
    )

    private fun taskItem(instanceId: String) = TaskInstance(
        instanceId = instanceId,
        changeId = instanceId.substringAfterLast("-"),
        repo = "test-owner/test-repo",
        baseCommit = "base-sha",
        patch = "diff --git a/Main.kt b/Main.kt",
        testPatch = null,
        problemStatement = "Some problem",
        hintsText = null,
        tags = emptyList(),
        createdAt = CREATED_AT,
        issueNumbers = null,
        failToPass = listOf(TestSuite("FailingTest")),
        passToPass = emptyList(),
        dockerFileContent = null,
        postCloneScript = null,
        postCloneScriptName = null,
        url = null,
        isCommit = false,
        status = TaskStatus.PENDING,
        httpUrl = null,
        sshUrl = null,
        version = null,
    )

    private fun ApplicationTestBuilder.configureTestApp() {
        application {
            configurePlugins()
            configureAuth(
                enabled = false,
                devUserEmail = tester.email,
                verifier = { null },
                resolveUser = { tester },
                resolveScope = { caller -> policy.scopeFor(caller) },
            )
            configureEndpoints(runService, orchestratorService, mockk())
        }
    }

    private fun ApplicationTestBuilder.httpClient() = createClient {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }
}
