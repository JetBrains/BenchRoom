package org.jetbrains.research.benchmark.assistant.orchestrator.api

import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage

import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.testCollection
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.TokenVerifier
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.configureAuth
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.CollectionRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.ConfigRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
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
import kotlin.time.Instant

/** Driven over real HTTP: the path and response shape are what a client codes against. */
class TaskInstanceCountEndpointTest {

    private lateinit var userRepo: UserRepository
    private lateinit var policy: VisibilityPolicy
    private lateinit var tester: CallerIdentity.User

    private lateinit var configRepo: ConfigRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var taskInstanceRepo: TaskInstanceRepository
    private lateinit var runService: PipelineRunService
    private lateinit var orchestratorService: OrchestratorService

    companion object {
        private const val PRESET_NAME = "my-config"
        private const val COLLECTION_TAG = "my-tag"
        private const val BATCH_ID = "batch-1"
        private const val REPO = "test-owner/test-repo"
        private const val SECOND_REPO = "example-owner/second-repo"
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
        userRepo = UserRepository(Dispatchers.IO)
        policy = SharedPoolVisibilityPolicy(userRepo, SHARED_OWNER_EMAIL)
        tester = runBlocking { testCaller(userRepo) }
        configRepo = ConfigRepository(Dispatchers.IO)
        collectionRepo = CollectionRepository(Dispatchers.IO)
        taskInstanceRepo = TaskInstanceRepository(Dispatchers.IO)
        runService = PipelineRunService(mockk(relaxed = true), mockk(relaxed = true), taskInstanceRepo)
        orchestratorService = mockk()
    }

    @Test
    fun `collection count route reports the number of pending instances`() = testApplication {
        val collectionId = seedCollection("task-1", "task-2")
        configureTestApp()

        assertEquals(2, countAt("/api/task-instances/collection/$collectionId/count?status=PENDING"))
    }

    @Test
    fun `collection count route without a status counts every instance`() = testApplication {
        val collectionId = seedCollection("task-1", "task-2", "task-3")
        claimOne()
        configureTestApp()

        assertEquals(3, countAt("/api/task-instances/collection/$collectionId/count"))
        assertEquals(2, countAt("/api/task-instances/collection/$collectionId/count?status=PENDING"))
        assertEquals(1, countAt("/api/task-instances/collection/$collectionId/count?status=RUNNING"))
    }

    @Test
    fun `batch count route reports the number of pending instances in the batch`() = testApplication {
        seedCollection("task-1", "task-2")
        assignOneTo(BATCH_ID)
        configureTestApp()

        assertEquals(1, countAt("/api/task-instances/batch/$BATCH_ID/count?status=PENDING"))
        assertEquals(0, countAt("/api/task-instances/batch/other-batch/count?status=PENDING"))
    }

    @Test
    fun `count route rejects an unknown status`() = testApplication {
        val collectionId = seedCollection("task-1")
        configureTestApp()

        val response = httpClient().get("/api/task-instances/collection/$collectionId/count?status=NOPE")
        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    @Test
    fun `the claim route rejects an unknown stage`() = testApplication {
        seedCollection("task-1")
        assignOneTo(BATCH_ID)
        configureTestApp()

        assertEquals(HttpStatusCode.BadRequest, httpClient().post("/api/task-instances/batch/$BATCH_ID/claim?stage=NOPE").status)
    }

    @Test
    fun `the claim route rejects a claim without a stage`() = testApplication {
        val collectionId = seedCollection("task-1")
        assignOneTo(BATCH_ID)
        configureTestApp()

        val batchClaim = httpClient().post("/api/task-instances/batch/$BATCH_ID/claim")

        assertEquals(HttpStatusCode.BadRequest, batchClaim.status)
        assertEquals(1, countAt("/api/task-instances/collection/$collectionId/count?status=PENDING"), "A refused claim took a task")
    }

    @Test
    fun `the path the client used before this endpoint existed is still not served`() = testApplication {
        val collectionId = seedCollection("task-1")
        configureTestApp()

        val response = httpClient().get("/api/task-instances/pending/collection/$collectionId?status=PENDING")
        assertEquals(HttpStatusCode.NotFound, response.status)
    }

    @Test
    fun `collection stats route reports every tally in one response`() = testApplication {
        val collectionId = seedCollection("task-1", "task-2", "task-3")
        claimOne()
        configureTestApp()

        val body = jsonAt("/api/task-instances/collection/$collectionId/stats")

        assertEquals(3, body.getValue("total").jsonPrimitive.long)
        assertEquals(2, body.getValue("pending").jsonPrimitive.long)
        assertEquals(1, body.getValue("running").jsonPrimitive.long)
        assertEquals(0, body.getValue("success").jsonPrimitive.long)
        assertEquals(0, body.getValue("failed").jsonPrimitive.long)
        assertEquals(1, body.getValue("projects").jsonPrimitive.long)
    }

    @Test
    fun `batch stats route is scoped to the batch`() = testApplication {
        seedCollection("task-1", "task-2")
        assignOneTo(BATCH_ID)
        configureTestApp()

        assertEquals(1, jsonAt("/api/task-instances/batch/$BATCH_ID/stats").getValue("total").jsonPrimitive.long)
        assertEquals(0, jsonAt("/api/task-instances/batch/nope/stats").getValue("total").jsonPrimitive.long)
    }

    @Test
    fun `collection repositories route lists each repository of the instances once, sorted`() = testApplication {
        val collectionId = seedTasks(taskItem("task-1"), taskItem("task-2", repo = SECOND_REPO), taskItem("task-3"))
        configureTestApp()

        assertEquals(listOf(SECOND_REPO, REPO), repositoriesAt("/api/task-instances/collection/$collectionId/repositories"))
    }

    @Test
    fun `collection repositories route lists only those of the instances in the status asked for`() = testApplication {
        val collectionId = seedTasks(taskItem("task-1", repo = SECOND_REPO))
        claimOne()
        runBlocking { taskInstanceRepo.saveAll(collectionId, listOf(taskItem("task-2"))) }
        configureTestApp()

        assertEquals(listOf(REPO), repositoriesAt("/api/task-instances/collection/$collectionId/repositories?status=PENDING"))
        assertEquals(listOf(SECOND_REPO), repositoriesAt("/api/task-instances/collection/$collectionId/repositories?status=RUNNING"))
    }

    private suspend fun ApplicationTestBuilder.repositoriesAt(path: String): List<String> {
        val response = httpClient().get(path)
        assertEquals(HttpStatusCode.OK, response.status, "GET $path")
        return Json.parseToJsonElement(response.bodyAsText()).jsonArray.map { it.jsonPrimitive.content }
    }

    private suspend fun ApplicationTestBuilder.jsonAt(path: String): JsonObject {
        val response = httpClient().get(path)
        assertEquals(HttpStatusCode.OK, response.status, "GET $path")
        return Json.parseToJsonElement(response.bodyAsText()).jsonObject
    }

    private suspend fun ApplicationTestBuilder.countAt(path: String): Long {
        val response = httpClient().get(path)
        assertEquals(HttpStatusCode.OK, response.status, "GET $path")
        return Json.parseToJsonElement(response.bodyAsText()).jsonObject.getValue("count").jsonPrimitive.long
    }

    private fun seedCollection(vararg instanceIds: String): String = seedTasks(*instanceIds.map { taskItem(it) }.toTypedArray())

    private fun seedTasks(vararg tasks: TaskInstance): String = runBlocking {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        taskInstanceRepo.saveAll(collection.id, tasks.toList())
        collection.id
    }

    private fun assignOneTo(batchId: String) = runBlocking {
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(taskInstanceRepo.findPendingIds(collection.id, 1) to batchId),
            buildAssignments = emptyList(),
        )
    }

    /** Moves one instance from PENDING to RUNNING. */
    private fun claimOne() = runBlocking {
        assignOneTo("batch-for-claim")
        taskInstanceRepo.claimNextTaskInstance("batch-for-claim", ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All)
    }

    private fun taskItem(instanceId: String, repo: String = REPO) = TaskInstance(
        instanceId = instanceId,
        changeId = instanceId.substringAfterLast("-"),
        repo = repo,
        baseCommit = "base-sha",
        patch = "diff --git a/Main.kt b/Main.kt",
        testPatch = null,
        problemStatement = "Some problem",
        hintsText = null,
        tags = listOf("bug"),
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
                verifier =  { null },
                resolveUser = { tester },
                resolveScope = { caller -> policy.scopeFor(caller) },
            )
            configureEndpoints(
                runService = runService,
                orchestratorService = orchestratorService,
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
