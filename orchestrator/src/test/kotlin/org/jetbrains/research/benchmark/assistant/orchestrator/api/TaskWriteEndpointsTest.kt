package org.jetbrains.research.benchmark.assistant.orchestrator.api

import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import org.jetbrains.research.benchmark.assistant.common.model.request.SaveStageResultsRequest
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.headers
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.common.model.request.RecordValidationOutcomeRequest
import org.jetbrains.research.benchmark.assistant.common.model.request.UpdateTaskInstanceStatusRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.BasicAuthCredentials
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.configureAuth
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.ContainsResponse
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.Page
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.CollectionRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.ExecutionValidationMemoryRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.TaskInstanceRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.UserRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.arrangeTaskStatus
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.service.OrchestratorService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.PipelineRunService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.SharedPoolVisibilityPolicy
import org.jetbrains.research.benchmark.assistant.orchestrator.service.VisibilityPolicy
import org.jetbrains.research.benchmark.assistant.orchestrator.testAcceptedOutcome
import org.jetbrains.research.benchmark.assistant.orchestrator.testCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.testCollection
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Driven over real HTTP against a real [OrchestratorService]: the routes a validation worker uses to
 * move a task through its collection's lifecycle and to complete it with its outcome.
 */
class TaskWriteEndpointsTest {

    private lateinit var policy: VisibilityPolicy
    private lateinit var tester: CallerIdentity.User

    private lateinit var collectionRepo: CollectionRepository
    private lateinit var taskInstanceRepo: TaskInstanceRepository
    private lateinit var runService: PipelineRunService
    private lateinit var orchestratorService: OrchestratorService

    private lateinit var firstCollectionId: String
    private lateinit var secondCollectionId: String

    companion object {
        private val REPORT = buildJsonObject { put("baseImage", buildJsonObject { put("isDockerInDocker", false) }) }
        private const val FIRST_TAG = "first-dataset"
        private const val SECOND_TAG = "second-dataset"
        private const val TASK_ID = "test-owner_test-repo-1"
        private val SERVICE = Credentials("worker-user", "worker-pass")
        private val USER = Credentials("plain-user", "user-pass")

        @JvmStatic
        @BeforeAll
        fun setUpDatabase() {
            Database.connect(SingleConnectionDataSource())
        }
    }

    private data class Credentials(val username: String, val password: String) {
        val header: String get() = "Basic " + Base64.getEncoder().encodeToString("$username:$password".toByteArray())
    }

    @BeforeEach
    fun setUp() {
        resetDatabase()
        val userRepo = UserRepository(Dispatchers.IO)
        policy = SharedPoolVisibilityPolicy(userRepo, SHARED_OWNER_EMAIL)
        tester = runBlocking { testCaller(userRepo) }
        collectionRepo = CollectionRepository(Dispatchers.IO)
        taskInstanceRepo = TaskInstanceRepository(Dispatchers.IO)
        runService = PipelineRunService(mockk(relaxed = true), mockk(relaxed = true), taskInstanceRepo)
        orchestratorService = OrchestratorService(
            runRepo = mockk(relaxed = true),
            batchRepo = mockk(relaxed = true),
            buildRepo = mockk(relaxed = true),
            collectionRepo = collectionRepo,
            configRepo = mockk(relaxed = true),
            taskInstanceRepo = taskInstanceRepo,
            executionValidationMemoryRepo = ExecutionValidationMemoryRepository(Dispatchers.IO),
            teamCityClient = mockk(relaxed = true),
        )
        runBlocking {
            firstCollectionId = collectionRepo.testCollection(FIRST_TAG, tester).id
            secondCollectionId = collectionRepo.testCollection(SECOND_TAG, tester).id
            taskInstanceRepo.saveAll(firstCollectionId, listOf(taskItem()))
            taskInstanceRepo.saveAll(secondCollectionId, listOf(taskItem()))
        }
    }

    @Test
    fun `contains reports a task the collection holds`() = testApplication {
        configureTestApp()

        assertEquals(ContainsResponse(true), contains(firstCollectionId, TASK_ID))
        assertEquals(ContainsResponse(false), contains(firstCollectionId, "test-owner_test-repo-2"))
    }

    @Test
    fun `a status update moves the claimed task in that collection only`() = testApplication {
        configureTestApp()
        val batchId = claim(firstCollectionId).batchId

        val response = updateStatus(UpdateTaskInstanceStatusRequest(collectionId = firstCollectionId, batchId = batchId, status = TaskStatus.FAILED))

        assertEquals(HttpStatusCode.OK, response)
        assertEquals(TaskStatus.FAILED, taskIn(firstCollectionId).status)
        assertEquals(TaskStatus.PENDING, taskIn(secondCollectionId).status)
    }

    @Test
    fun `a write for a task removed and found again while its old claim ran answers 410 Gone and leaves the new task alone`() = testApplication {
        configureTestApp()
        val claimed = claim(firstCollectionId)
        taskInstanceRepo.deleteTaskInstance(firstCollectionId, TASK_ID)
        taskInstanceRepo.saveAll(firstCollectionId, listOf(taskItem()))

        val response = recordOutcome(RecordValidationOutcomeRequest(firstCollectionId, claimed.batchId, testAcceptedOutcome(TASK_ID)))

        assertEquals(HttpStatusCode.Gone, response)
        assertEquals(TaskStatus.PENDING, taskIn(firstCollectionId).status)
    }

    @Test
    fun `a status write for a claimed task that was removed answers 410 Gone`() = testApplication {
        configureTestApp()
        val claimed = claim(firstCollectionId)
        taskInstanceRepo.deleteTaskInstance(firstCollectionId, TASK_ID)

        val response = updateStatus(UpdateTaskInstanceStatusRequest(collectionId = firstCollectionId, batchId = claimed.batchId, status = TaskStatus.PENDING))

        assertEquals(HttpStatusCode.Gone, response)
    }

    @Test
    fun `saved stage results put the claimed task back to wait for the next stage, in that collection only`() = testApplication {
        configureTestApp()
        val claimed = claim(firstCollectionId)

        val response = saveStageResults(SaveStageResultsRequest(firstCollectionId, claimed.batchId, claimed.task.copy(executionValidationReport = REPORT)))

        assertEquals(HttpStatusCode.OK, response)
        assertEquals(TaskStatus.PENDING, taskIn(firstCollectionId).status)
        assertEquals(REPORT, taskIn(firstCollectionId).executionValidationReport)
        assertNull(taskIn(secondCollectionId).executionValidationReport)
        assertEquals(TASK_ID, claim(firstCollectionId, ValidationStage.DOCKERFILE_VALIDATION).task.instanceId)
    }

    @Test
    fun `stage results for another task than the path's are a bad request`() = testApplication {
        configureTestApp()
        val claimed = claim(firstCollectionId)

        val response = saveStageResults(SaveStageResultsRequest(firstCollectionId, claimed.batchId, claimed.task.copy(instanceId = "other-task")))

        assertEquals(HttpStatusCode.BadRequest, response)
        assertEquals(TaskStatus.RUNNING, taskIn(firstCollectionId).status)
    }

    @Test
    fun `stage results for a claimed task that was removed answer 410 Gone`() = testApplication {
        configureTestApp()
        val claimed = claim(firstCollectionId)
        taskInstanceRepo.deleteTaskInstance(firstCollectionId, TASK_ID)

        val response = saveStageResults(SaveStageResultsRequest(firstCollectionId, claimed.batchId, claimed.task))

        assertEquals(HttpStatusCode.Gone, response)
    }

    @Test
    fun `an outcome for a claimed task that was removed answers 410 Gone`() = testApplication {
        configureTestApp()
        val claimed = claim(firstCollectionId)
        taskInstanceRepo.deleteTaskInstance(firstCollectionId, TASK_ID)
        val outcome = ExecutionValidationMemoryStatus.Rejected(TASK_ID, ValidationStrategy.SWE_BENCH, "no tests")

        val response = recordOutcome(RecordValidationOutcomeRequest(collectionId = firstCollectionId, batchId = claimed.batchId, outcome = outcome))

        assertEquals(HttpStatusCode.Gone, response)
    }

    @Test
    fun `the owner removes a task from the collection whatever its status`() = testApplication {
        configureTestApp()
        arrangeTaskStatus(firstCollectionId, TASK_ID, TaskStatus.RUNNING)

        val response = removeTask(firstCollectionId)

        assertEquals(HttpStatusCode.NoContent, response)
        assertEquals(0L, taskInstanceRepo.countByCollectionId(firstCollectionId, OwnerScope.All))
        assertEquals(1L, taskInstanceRepo.countByCollectionId(secondCollectionId, OwnerScope.All))
    }

    @Test
    fun `a service account cannot remove a task`() = testApplication {
        configureTestApp()

        assertEquals(HttpStatusCode.Forbidden, removeTask(firstCollectionId, SERVICE))
    }

    @Test
    fun `removing a task the collection does not hold is refused`() = testApplication {
        configureTestApp()
        taskInstanceRepo.deleteTaskInstance(firstCollectionId, TASK_ID)

        assertEquals(HttpStatusCode.NotFound, removeTask(firstCollectionId))
    }

    @Test
    fun `a user cannot remove a task from a collection someone else owns`() = testApplication {
        configureTestApp()
        val other = UserRepository(Dispatchers.IO).findOrCreate("other@example.com")
        val otherCollectionId = checkNotNull(collectionRepo.createIfTagFree("other-dataset", other.id, other.email)).id
        taskInstanceRepo.saveAll(otherCollectionId, listOf(taskItem()))

        assertEquals(HttpStatusCode.NotFound, removeTask("other-dataset"))
        assertEquals(1L, taskInstanceRepo.countByCollectionId(otherCollectionId, OwnerScope.All))
    }

    @Test
    fun `a retry goes back to the queue with its attempt count`() = testApplication {
        configureTestApp()
        val batchId = claim(firstCollectionId).batchId

        val response = updateStatus(UpdateTaskInstanceStatusRequest(collectionId = firstCollectionId, batchId = batchId, status = TaskStatus.PENDING, attempt = 2))

        assertEquals(HttpStatusCode.OK, response)
        assertEquals(TaskStatus.PENDING, taskIn(firstCollectionId).status)
        assertEquals(2, taskIn(firstCollectionId).attempt)
    }

    @Test
    fun `a status write for a claim in another collection is gone`() = testApplication {
        val third = collectionRepo.testCollection("third-dataset", tester).id
        configureTestApp()
        val batchId = claim(firstCollectionId).batchId

        val response = updateStatus(UpdateTaskInstanceStatusRequest(collectionId = third, batchId = batchId, status = TaskStatus.SUCCESS))

        assertEquals(HttpStatusCode.Gone, response)
    }

    @Test
    fun `a status write without the batch it claimed from is a bad request`() = testApplication {
        configureTestApp()

        val response = httpClient().put("/api/task-instances/$TASK_ID/status") {
            contentType(ContentType.Application.Json)
            headers { append(HttpHeaders.Authorization, SERVICE.header) }
            setBody("""{"collectionId":"$firstCollectionId","status":"FAILED"}""")
        }.status

        assertEquals(HttpStatusCode.BadRequest, response)
        assertEquals(TaskStatus.PENDING, taskIn(firstCollectionId).status)
    }

    @Test
    fun `an acceptance completes the task in its collection and is shared under its strategy`() = testApplication {
        val outcome = testAcceptedOutcome(TASK_ID)
        configureTestApp()

        val validated = taskItem().copy(url = "https://github.com/test-owner/test-repo")
        val batchId = claim(firstCollectionId).batchId
        assertEquals(HttpStatusCode.OK, recordOutcome(RecordValidationOutcomeRequest(firstCollectionId, batchId, outcome, validated)))

        val task = taskIn(firstCollectionId)
        assertEquals("https://github.com/test-owner/test-repo", task.url)
        assertEquals(TaskStatus.SUCCESS, task.status)
        assertEquals(ValidationStrategy.SWE_BENCH, task.validationStrategy)
        assertEquals(outcome.tests.failToPass, task.failToPass)
        assertEquals(outcome.environment.dockerFileContent, task.dockerFileContent)
        assertEquals(TaskStatus.PENDING, taskIn(secondCollectionId).status)
        assertEquals(outcome, validatedTask("swe_bench"))
    }

    @Test
    fun `a rejection fails the task with its strategy, and nothing is shared`() = testApplication {
        configureTestApp()
        val rejection = ExecutionValidationMemoryStatus.Rejected(TASK_ID, ValidationStrategy.BUILDABLE_CHECK, "does not build")
        val batchId = claim(firstCollectionId).batchId

        assertEquals(HttpStatusCode.OK, recordOutcome(RecordValidationOutcomeRequest(firstCollectionId, batchId, rejection)))

        val task = taskIn(firstCollectionId)
        assertEquals(TaskStatus.FAILED, task.status)
        assertEquals(ValidationStrategy.BUILDABLE_CHECK, task.validationStrategy)
        assertNull(task.failToPass)
        assertEquals(HttpStatusCode.NotFound, validatedTaskStatus("BUILDABLE_CHECK"))
    }

    @Test
    fun `an outcome for another task than the path names is a bad request`() = testApplication {
        configureTestApp()

        val batchId = claim(firstCollectionId).batchId

        val response = recordOutcome(RecordValidationOutcomeRequest(firstCollectionId, batchId, testAcceptedOutcome("test-owner_test-repo-2")))

        assertEquals(HttpStatusCode.BadRequest, response)
        assertEquals(TaskStatus.RUNNING, taskIn(firstCollectionId).status)
    }

    @Test
    fun `an outcome carrying another task than the path names is a bad request`() = testApplication {
        configureTestApp()
        val otherTask = taskItem().copy(instanceId = "test-owner_test-repo-2")
        val batchId = claim(firstCollectionId).batchId

        val response = recordOutcome(RecordValidationOutcomeRequest(firstCollectionId, batchId, testAcceptedOutcome(TASK_ID), otherTask))

        assertEquals(HttpStatusCode.BadRequest, response)
        assertEquals(TaskStatus.RUNNING, taskIn(firstCollectionId).status)
    }

    @Test
    fun `an outcome for a claim in another collection is gone`() = testApplication {
        val third = collectionRepo.testCollection("third-dataset", tester).id
        configureTestApp()
        val batchId = claim(firstCollectionId).batchId

        assertEquals(HttpStatusCode.Gone, recordOutcome(RecordValidationOutcomeRequest(third, batchId, testAcceptedOutcome(TASK_ID))))
        assertEquals(HttpStatusCode.NotFound, validatedTaskStatus("SWE_BENCH"))
    }

    @Test
    fun `only service accounts write tasks`() = testApplication {
        configureTestApp()

        val batchId = claim(firstCollectionId).batchId

        val statusUpdate = updateStatus(UpdateTaskInstanceStatusRequest(firstCollectionId, batchId, TaskStatus.FAILED), USER)
        val outcome = recordOutcome(RecordValidationOutcomeRequest(firstCollectionId, batchId, testAcceptedOutcome(TASK_ID)), USER)

        assertEquals(HttpStatusCode.Forbidden, statusUpdate)
        assertEquals(HttpStatusCode.Forbidden, outcome)
        assertEquals(TaskStatus.RUNNING, taskIn(firstCollectionId).status)
        assertEquals(HttpStatusCode.NotFound, validatedTaskStatus("SWE_BENCH"))
    }

    @Test
    fun `with auth disabled the dev user writes tasks like a worker`() = testApplication {
        configureTestApp(authEnabled = false)
        val batchId = claim(firstCollectionId).batchId

        val statusUpdate = updateStatus(UpdateTaskInstanceStatusRequest(firstCollectionId, batchId, TaskStatus.RUNNING), credentials = null)
        val outcome = recordOutcome(RecordValidationOutcomeRequest(firstCollectionId, batchId, testAcceptedOutcome(TASK_ID)), credentials = null)

        assertEquals(HttpStatusCode.OK, statusUpdate)
        assertEquals(HttpStatusCode.OK, outcome)
        assertEquals(TaskStatus.SUCCESS, taskIn(firstCollectionId).status)
    }

    @Test
    fun `an unknown strategy is a bad request`() = testApplication {
        configureTestApp()

        assertEquals(HttpStatusCode.BadRequest, validatedTaskStatus("NOPE"))
    }

    /** Claims from the collection's batch, after putting its unbatched PENDING tasks there as a validation run does. */
    private suspend fun ApplicationTestBuilder.claim(
        collection: String,
        stage: ValidationStage = ValidationStage.EXECUTION_VALIDATION,
    ): Claimed {
        val batch = "batch-$collection"
        val pending = taskInstanceRepo.findPendingIds(collection, Int.MAX_VALUE)
        if (pending.isNotEmpty()) taskInstanceRepo.assignBatchesAndBuilds(listOf(pending to batch), buildAssignments = emptyList())
        val task: TaskInstance = httpClient().post("/api/task-instances/batch/$batch/claim?stage=$stage") {
            headers { append(HttpHeaders.Authorization, SERVICE.header) }
        }.body()
        return Claimed(batch, task)
    }

    /** A task a worker claimed, with the batch its writes name. */
    private data class Claimed(val batchId: String, val task: TaskInstance)

    private suspend fun ApplicationTestBuilder.removeTask(collection: String, credentials: Credentials = USER): HttpStatusCode =
        httpClient().delete("/api/collections/$collection/task-instances/$TASK_ID") {
            headers { append(HttpHeaders.Authorization, credentials.header) }
        }.status

    private suspend fun ApplicationTestBuilder.contains(collection: String, taskInstanceId: String): ContainsResponse =
        httpClient().get("/api/task-instances/collection/$collection/contains/$taskInstanceId") {
            headers { append(HttpHeaders.Authorization, SERVICE.header) }
        }.body()

    private suspend fun ApplicationTestBuilder.updateStatus(
        request: UpdateTaskInstanceStatusRequest,
        credentials: Credentials? = SERVICE,
    ): HttpStatusCode =
        httpClient().put("/api/task-instances/$TASK_ID/status") {
            contentType(ContentType.Application.Json)
            credentials?.let { headers { append(HttpHeaders.Authorization, it.header) } }
            setBody(request)
        }.status

    private suspend fun ApplicationTestBuilder.saveStageResults(request: SaveStageResultsRequest): HttpStatusCode =
        httpClient().put("/api/task-instances/$TASK_ID/stage-results") {
            contentType(ContentType.Application.Json)
            headers { append(HttpHeaders.Authorization, SERVICE.header) }
            setBody(request)
        }.status

    private suspend fun ApplicationTestBuilder.recordOutcome(
        request: RecordValidationOutcomeRequest,
        credentials: Credentials? = SERVICE,
    ): HttpStatusCode =
        httpClient().put("/api/task-instances/$TASK_ID/outcome") {
            contentType(ContentType.Application.Json)
            credentials?.let { headers { append(HttpHeaders.Authorization, it.header) } }
            setBody(request)
        }.status

    private suspend fun ApplicationTestBuilder.validatedTaskStatus(strategy: String): HttpStatusCode =
        httpClient().get("/api/execution-validation-memory/$TASK_ID/$strategy") {
            headers { append(HttpHeaders.Authorization, SERVICE.header) }
        }.status

    private suspend fun ApplicationTestBuilder.validatedTask(strategy: String): ExecutionValidationMemoryStatus =
        httpClient().get("/api/execution-validation-memory/$TASK_ID/$strategy") {
            headers { append(HttpHeaders.Authorization, SERVICE.header) }
        }.body()

    private fun taskIn(collectionId: String): TaskInstance = runBlocking {
        taskInstanceRepo.findByCollectionId(collectionId, OwnerScope.All, page = Page.UNBOUNDED).single()
    }

    private fun taskItem() = TaskInstance(
        instanceId = TASK_ID,
        changeId = "1",
        repo = "test-owner/test-repo",
        baseCommit = "base-sha",
        patch = "diff --git a/Main.kt b/Main.kt",
        problemStatement = "Some problem",
        createdAt = Instant.parse("2024-01-01T00:00:00Z"),
        isCommit = false,
        status = TaskStatus.PENDING,
    )

    private fun ApplicationTestBuilder.configureTestApp(authEnabled: Boolean = true) {
        application {
            configurePlugins()
            configureAuth(
                enabled = authEnabled,
                devUserEmail = tester.email,
                verifier = { null },
                basicAuthCredentials = listOf(
                    BasicAuthCredentials.ServiceCredentials("worker", SERVICE.username, SecretToken(SERVICE.password)),
                    BasicAuthCredentials.UserCredentials(USER.username, SecretToken(USER.password), tester.email),
                ),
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
