package org.jetbrains.research.benchmark.assistant.orchestrator.api

import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.configureAuth
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.HarborExportCheckResponse
import org.jetbrains.research.benchmark.assistant.orchestrator.service.ErrorKind
import org.jetbrains.research.benchmark.assistant.orchestrator.service.ServiceResult
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.toDatasetTask
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.CollectionRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.ConfigRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.TaskInstanceRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.UserRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.arrangeTaskStatus
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.service.OrchestratorService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.PipelineRunService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.SharedPoolVisibilityPolicy
import org.jetbrains.research.benchmark.assistant.orchestrator.service.VisibilityPolicy
import org.jetbrains.research.benchmark.assistant.orchestrator.testCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.testCollection
import org.jetbrains.research.benchmark.assistant.orchestrator.createPresetFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.util.serializeTasksToString
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Driven over real HTTP: what this route must get right is the browser's side of it. */
class DatasetDownloadEndpointTest {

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
        private const val COLLECTION_TAG = "nightly-kotlin"
        private const val REPO = "test-owner/test-repo"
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
    fun `serves the dataset as a named attachment`() = testApplication {
        val collectionId = seed("task-1", "task-2")
        configureTestApp()

        val response = httpClient().get("/api/collections/$collectionId/dataset")

        assertEquals(HttpStatusCode.OK, response.status)
        val disposition = response.headers[HttpHeaders.ContentDisposition]
        assertTrue(
            disposition!!.startsWith("attachment"),
            "a download has to be an attachment, was: $disposition",
        )
        assertTrue(disposition.contains("$COLLECTION_TAG.json"), "filename missing from: $disposition")
    }

    @Test
    fun `the body is the dataset file for every task in the collection`() = testApplication {
        val collectionId = seed("task-1", "task-2", "task-3")
        configureTestApp()

        val response = httpClient().get("/api/collections/$collectionId/dataset")

        assertEquals(datasetFileOf("task-1", "task-2", "task-3"), response.bodyAsText())
    }

    // Unvalidated and rejected tasks are in the file too: the whole point of the download is
    // getting at what the orchestrator collected, whatever state it reached.
    @Test
    fun `exports pending tasks, not only accepted ones`() = testApplication {
        val collectionId = seed("task-1", "task-2")
        configureTestApp()

        val body = httpClient().get("/api/collections/$collectionId/dataset").bodyAsText()

        assertTrue(body.contains("\"task-1\""), "pending task missing from the file")
        assertTrue(body.contains("\"task-2\""), "pending task missing from the file")
    }

    @Test
    fun `a status filter narrows the file to those tasks`() = testApplication {
        val collectionId = seed("task-1", "task-2")
        markSucceeded("task-1")
        configureTestApp()

        val body = httpClient().get("/api/collections/$collectionId/dataset?status=SUCCESS").bodyAsText()

        assertEquals(datasetFileOf("task-1"), body)
    }

    // The file is sorted by instance id, and the query is what sorts it — so the rows go in
    // out of order on purpose.
    @Test
    fun `the file is sorted by instance id whatever order the rows were stored in`() = testApplication {
        val collectionId = seed("task-c", "task-a", "task-b")
        configureTestApp()

        val body = httpClient().get("/api/collections/$collectionId/dataset").bodyAsText()

        assertEquals(datasetFileOf("task-a", "task-b", "task-c"), body)
        assertTrue(body.indexOf("task-a") < body.indexOf("task-b"), "rows not in instance-id order")
        assertTrue(body.indexOf("task-b") < body.indexOf("task-c"), "rows not in instance-id order")
    }

    @Test
    fun `an empty collection downloads as an empty dataset rather than an error`() = testApplication {
        val collectionId = seed()
        configureTestApp()

        val response = httpClient().get("/api/collections/$collectionId/dataset")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("[]", response.bodyAsText())
    }

    @Test
    fun `an unknown collection is a 404`() = testApplication {
        seed("task-1")
        configureTestApp()

        val response = httpClient().get("/api/collections/no-such-dataset/dataset")

        assertEquals(HttpStatusCode.NotFound, response.status)
    }

    @Test
    fun `an unknown status is rejected rather than ignored`() = testApplication {
        val collectionId = seed("task-1")
        configureTestApp()

        val response = httpClient().get("/api/collections/$collectionId/dataset?status=NOPE")

        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    @Test
    fun `the harbor format serves the accepted tasks as a named zip attachment`() = testApplication {
        val collectionId = seedTasks(harborReadyTaskItem("task-1"), harborReadyTaskItem("task-2"))
        markSucceeded("task-1")
        configureTestApp()

        val response = httpClient().get("/api/collections/$collectionId/dataset?format=harbor")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(ContentType.Application.Zip, response.contentType()?.withoutParameters())
        val disposition = response.headers[HttpHeaders.ContentDisposition]!!
        assertTrue(disposition.startsWith("attachment"), "a download has to be an attachment, was: $disposition")
        assertTrue(disposition.contains("$COLLECTION_TAG-harbor.zip"), "filename missing from: $disposition")
        assertEquals(setOf("$COLLECTION_TAG/task-1"), taskDirectoriesIn(response.body<ByteArray>()))
    }

    @Test
    fun `the harbor download leaves out the accepted tasks that cannot be converted`() = testApplication {
        val collectionId = seedTasks(harborReadyTaskItem("task-1"), taskItem("task-2"))
        markSucceeded("task-1")
        markSucceeded("task-2")
        configureTestApp()

        val response = httpClient().get("/api/collections/$collectionId/dataset?format=harbor")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(setOf("$COLLECTION_TAG/task-1"), taskDirectoriesIn(response.body<ByteArray>()))
    }

    @Test
    fun `the harbor check names the accepted tasks that cannot be converted`() = testApplication {
        val collectionId = seedTasks(harborReadyTaskItem("task-1"), taskItem("task-2"), taskItem("task-3"))
        markSucceeded("task-1")
        markSucceeded("task-2")
        configureTestApp()

        val response = httpClient().get("/api/collections/$collectionId/dataset/harbor-check")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(listOf("task-2"), response.body<HarborExportCheckResponse>().unconvertible.map { it.instanceId })
    }

    @Test
    fun `a harbor download of tasks that are not accepted is rejected`() = testApplication {
        val collectionId = seedTasks(harborReadyTaskItem("task-1"))
        configureTestApp()

        val response = httpClient().get("/api/collections/$collectionId/dataset?format=harbor&status=PENDING")

        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    @Test
    fun `an unknown format is rejected rather than ignored`() = testApplication {
        val collectionId = seed("task-1")
        configureTestApp()

        val response = httpClient().get("/api/collections/$collectionId/dataset?format=tar")

        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    /** What the pipeline's own writer would produce for these tasks, in this order. */
    private fun datasetFileOf(vararg instanceIds: String): String =
        serializeTasksToString(instanceIds.map { taskItem(it).toDatasetTask() }, SWETask.serializer())

    private fun seed(vararg instanceIds: String): String = seedTasks(*instanceIds.map { taskItem(it) }.toTypedArray())

    private fun seedTasks(vararg tasks: TaskInstance): String = runBlocking {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val collection = assertNotNull(collectionRepo.createIfTagFree(tag = COLLECTION_TAG, ownerId = tester.id, ownerEmail = tester.email))
        if (tasks.isNotEmpty()) {
            taskInstanceRepo.saveAll(collection.id, tasks.toList())
        }
        coEvery { orchestratorService.getCollectionById(collection.id, any()) } returns
            ServiceResult.Success(collection)
        coEvery { orchestratorService.getCollectionById(match { it != collection.id }, any()) } returns
            ServiceResult.Error("No collection", ErrorKind.NotFound)
        collection.id
    }

    private fun markSucceeded(instanceId: String) = runBlocking {
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        arrangeTaskStatus(collection.id, instanceId, TaskStatus.SUCCESS)
    }

    private fun taskItem(instanceId: String) = TaskInstance(
        instanceId = instanceId,
        changeId = instanceId.substringAfterLast("-"),
        repo = REPO,
        baseCommit = "base-sha",
        patch = "diff --git a/Main.kt b/Main.kt",
        problemStatement = "Some problem",
        tags = listOf("bug"),
        createdAt = CREATED_AT,
        failToPass = listOf(TestSuite("FailingTest")),
        passToPass = emptyList(),
        isCommit = false,
        status = TaskStatus.PENDING,
    )

    /** A task as validation leaves it: with the environment and test commands a Harbor task needs. */
    private fun harborReadyTaskItem(instanceId: String) = taskItem(instanceId).copy(
        testPatch = "diff --git a/MainTest.kt b/MainTest.kt",
        failToPass = listOf(TestSuite("FailingTest", executionCommand = "./gradlew test --tests FailingTest")),
        dockerFileContent = "FROM openjdk:21",
        imageUrl = "registry.example.com/img:1",
    )

    private fun taskDirectoriesIn(zip: ByteArray): Set<String> {
        val directories = mutableSetOf<String>()
        ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                directories += entry.name.split("/").take(2).joinToString("/")
            }
        }
        return directories
    }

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
