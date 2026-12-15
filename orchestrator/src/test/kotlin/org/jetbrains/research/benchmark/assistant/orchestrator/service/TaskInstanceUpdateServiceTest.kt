package org.jetbrains.research.benchmark.assistant.orchestrator.service
import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.testCollection
import org.jetbrains.research.benchmark.assistant.orchestrator.createPresetFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.testCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.UserRepository
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.CollectionRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.CommitsTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.ConfigRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.PullRequestsTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.TaskInstanceRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.TaskInstancesTable
import org.jetbrains.research.benchmark.assistant.orchestrator.arrangeTaskStatus
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

class TaskInstanceUpdateServiceTest {

    private lateinit var userRepo: UserRepository
    private lateinit var policy: VisibilityPolicy
    private lateinit var tester: CallerIdentity.User

    private lateinit var configRepo: ConfigRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var taskInstanceRepo: TaskInstanceRepository
    private lateinit var service: OrchestratorService
    private lateinit var collectionId: String

    companion object {
        private const val PRESET_NAME = "my-preset"
        private const val COLLECTION_TAG = "my-tag"
        private const val INSTANCE_ID = "task-pr-1"
        private const val REPO = "test-owner/test-repo"
        private const val BASE_COMMIT = "base-sha"
        private const val ORIGINAL_PATCH = "diff --git a/Main.kt b/Main.kt"
        private const val UPDATED_PATCH = "diff --git a/Updated.kt b/Updated.kt"
        private const val ORIGINAL_PROBLEM = "Original problem"
        private const val UPDATED_PROBLEM = "Updated problem statement"
        private const val URL = "https://github.com/"
        private val CREATED_AT = Instant.parse("2024-01-01T00:00:00Z")
        private val UPDATED_CREATED_AT = Instant.parse("2025-06-01T12:00:00Z")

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
        service = orchestratorService()
    }

    @Test
    fun `update task instances overwrites mutable fields`() = runTest {
        createCollectionAndUpload(taskItem(instanceId = INSTANCE_ID, patch = ORIGINAL_PATCH, problemStatement = ORIGINAL_PROBLEM))

        val result = service.updateTaskInstances(collectionId, listOf(
            taskItem(instanceId = INSTANCE_ID, patch = UPDATED_PATCH, problemStatement = UPDATED_PROBLEM)
        ), policy.scopeFor(tester))

        assertIs<ServiceResult.Success<Int>>(result)
        assertEquals(1, result.value)

        val updated = taskInstanceRepo.findByTaskInstanceId(INSTANCE_ID, OwnerScope.All)
        assertNotNull(updated)
        assertEquals(UPDATED_PATCH, updated.patch)
        assertEquals(UPDATED_PROBLEM, updated.problemStatement)
    }

    @Test
    fun `update task instances returns error for unknown instance id`() = runTest {
        createCollectionAndUpload()

        val result = service.updateTaskInstances(collectionId, listOf(
            taskItem(instanceId = "non-existent-id")
        ), policy.scopeFor(tester))

        assertIs<ServiceResult.Error>(result)
    }

    @Test
    fun `update task instances updates multiple items`() = runTest {
        createCollectionAndUpload(
            taskItem(instanceId = "task-1", patch = ORIGINAL_PATCH),
            taskItem(instanceId = "task-2", patch = ORIGINAL_PATCH, isCommit = true),
        )

        val result = service.updateTaskInstances(collectionId, listOf(
            taskItem(instanceId = "task-1", patch = UPDATED_PATCH),
            taskItem(instanceId = "task-2", patch = UPDATED_PATCH, isCommit = true),
        ), policy.scopeFor(tester))

        assertIs<ServiceResult.Success<Int>>(result)
        assertEquals(2, result.value)
        assertEquals(UPDATED_PATCH, taskInstanceRepo.findByTaskInstanceId("task-1", OwnerScope.All)?.patch)
        assertEquals(UPDATED_PATCH, taskInstanceRepo.findByTaskInstanceId("task-2", OwnerScope.All)?.patch)
    }

    @Test
    fun `update task instances updates test suites`() = runTest {
        val originalFailToPass = listOf(TestSuite("OldTest", executionCommand = "mvn test -Dtest=OldTest"))
        val updatedFailToPass = listOf(TestSuite("NewTest", executionCommand = "mvn test -Dtest=NewTest"))
        createCollectionAndUpload(taskItem(instanceId = INSTANCE_ID, failToPass = originalFailToPass))

        service.updateTaskInstances(collectionId, listOf(taskItem(instanceId = INSTANCE_ID, failToPass = updatedFailToPass)), policy.scopeFor(tester))

        val updated = taskInstanceRepo.findByTaskInstanceId(INSTANCE_ID, OwnerScope.All)
        assertNotNull(updated)
        assertEquals(updatedFailToPass, updated.failToPass)
    }

    @Test
    fun `update task instances updates tags`() = runTest {
        createCollectionAndUpload(taskItem(instanceId = INSTANCE_ID, tags = listOf("old-tag")))

        service.updateTaskInstances(collectionId, listOf(taskItem(instanceId = INSTANCE_ID, tags = listOf("new-tag-1", "new-tag-2"))), policy.scopeFor(tester))

        val updated = taskInstanceRepo.findByTaskInstanceId(INSTANCE_ID, OwnerScope.All)
        assertNotNull(updated)
        assertEquals(listOf("new-tag-1", "new-tag-2"), updated.tags)
    }

    @Test
    fun `update task instances upserts setup scripts`() = runTest {
        createCollectionAndUpload(taskItem(
            instanceId = INSTANCE_ID,
            dockerFileContent = "FROM ubuntu:22.04",
            imageUrl = INSTANCE_ID,
            postCloneScript = "echo original",
            postCloneScriptName = "setup.sh",
        ))

        service.updateTaskInstances(collectionId, listOf(taskItem(
            instanceId = INSTANCE_ID,
            dockerFileContent = "FROM ubuntu:24.04",
            imageUrl = INSTANCE_ID,
            postCloneScript = "echo updated",
            postCloneScriptName = "setup.sh",
        )), policy.scopeFor(tester))

        val updated = taskInstanceRepo.findByTaskInstanceId(INSTANCE_ID, OwnerScope.All)
        assertNotNull(updated)
        assertEquals("FROM ubuntu:24.04", updated.dockerFileContent)
        assertEquals("echo updated", updated.postCloneScript)

        assertEquals("FROM ubuntu:24.04", taskRow(INSTANCE_ID)[TaskInstancesTable.dockerFileContent])
    }

    @Test
    fun `update task instances updates url`() = runTest {
        createCollectionAndUpload(taskItem(instanceId = INSTANCE_ID, url = "https://github.com/old/repo"))

        service.updateTaskInstances(collectionId, listOf(taskItem(
            instanceId = INSTANCE_ID,
            url = "https://github.com/new/repo",
        )), policy.scopeFor(tester))

        val updated = taskInstanceRepo.findByTaskInstanceId(INSTANCE_ID, OwnerScope.All)
        assertNotNull(updated)
        assertEquals("https://github.com/new/repo", updated.url)
    }

    @Test
    fun `update task instances does not affect updatedAt of non-matching instances`() = runTest {
        createCollectionAndUpload(
            taskItem(instanceId = "task-a"),
            taskItem(instanceId = "task-b", isCommit = true),
        )
        val originalUpdatedAt = transaction {
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.taskInstanceId eq "task-b" }
                .single()[TaskInstancesTable.updatedAt]
        }

        service.updateTaskInstances(collectionId, listOf(taskItem(instanceId = "task-a", patch = UPDATED_PATCH)), policy.scopeFor(tester))

        val afterUpdatedAt = transaction {
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.taskInstanceId eq "task-b" }
                .single()[TaskInstancesTable.updatedAt]
        }
        assertEquals(originalUpdatedAt, afterUpdatedAt)
    }

    private suspend fun createCollectionAndUpload(vararg items: TaskInstance) {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        collectionId = collection.id
        service.uploadTaskInstances(collection.id, items.toList(), policy.scopeFor(tester))
    }


    private fun taskRow(instanceId: String) = transaction {
        TaskInstancesTable.selectAll()
            .where { TaskInstancesTable.taskInstanceId eq instanceId }
            .single()
    }

    @Test
    fun `update task instances updates issueNumbers and codeChangeCreatedAt`() = runTest {
        createCollectionAndUpload(taskItem(instanceId = INSTANCE_ID, issueNumbers = listOf("ISSUE-1")))

        service.updateTaskInstances(collectionId, listOf(taskItem(
            instanceId = INSTANCE_ID,
            issueNumbers = listOf("ISSUE-2", "ISSUE-3"),
            createdAt = UPDATED_CREATED_AT,
        )), policy.scopeFor(tester))

        val updated = taskInstanceRepo.findByTaskInstanceId(INSTANCE_ID, OwnerScope.All)
        assertNotNull(updated)
        assertEquals(listOf("ISSUE-2", "ISSUE-3"), updated.issueNumbers)
        assertEquals(UPDATED_CREATED_AT, updated.createdAt)
    }

    @Test
    fun `update task instances inserts and links pull request`() = runTest {
        createCollectionAndUpload(taskItem(instanceId = INSTANCE_ID, isCommit = false))

        service.updateTaskInstances(collectionId, listOf(taskItem(instanceId = INSTANCE_ID, isCommit = false)), policy.scopeFor(tester))

        val row = taskRow(INSTANCE_ID)
        assertNotNull(row[TaskInstancesTable.pullRequestId])
        assertNull(row[TaskInstancesTable.commitId])

        val prNumber = INSTANCE_ID.substringAfterLast("-").toInt()
        val pr = transaction {
            PullRequestsTable.selectAll()
                .where { PullRequestsTable.number eq prNumber }
                .singleOrNull()
        }
        assertNotNull(pr)
    }

    @Test
    fun `update task instances does not change the status column`() = runTest {
        createCollectionAndUpload(taskItem(instanceId = INSTANCE_ID))
        val collectionId = collectionRepo.testCollection(COLLECTION_TAG, tester).id
        arrangeTaskStatus(collectionId, INSTANCE_ID, TaskStatus.RUNNING)

        service.updateTaskInstances(collectionId, listOf(taskItem(
            instanceId = INSTANCE_ID,
            patch = UPDATED_PATCH,
        ).copy(status = TaskStatus.SUCCESS)), policy.scopeFor(tester))

        val statusInDb = transaction {
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.taskInstanceId eq INSTANCE_ID }
                .single()[TaskInstancesTable.status]
        }
        assertEquals(TaskStatus.RUNNING.name, statusInDb)
        assertEquals(UPDATED_PATCH, taskInstanceRepo.findByTaskInstanceId(INSTANCE_ID, OwnerScope.All)?.patch)
    }

    @Test
    fun `update task instances inserts and links commit when isCommit is true`() = runTest {
        createCollectionAndUpload(taskItem(instanceId = "task-commit-1", isCommit = true))

        service.updateTaskInstances(collectionId, listOf(taskItem(instanceId = "task-commit-1", isCommit = true)), policy.scopeFor(tester))

        val row = taskRow("task-commit-1")
        assertNotNull(row[TaskInstancesTable.commitId])
        assertNull(row[TaskInstancesTable.pullRequestId])

        val commit = transaction {
            CommitsTable.selectAll()
                .where { CommitsTable.sha eq BASE_COMMIT }
                .singleOrNull()
        }
        assertNotNull(commit)
    }

    private fun taskItem(
        instanceId: String = INSTANCE_ID,
        changeId: String = instanceId.substringAfterLast("-"),
        patch: String = ORIGINAL_PATCH,
        problemStatement: String = ORIGINAL_PROBLEM,
        isCommit: Boolean = false,
        tags: List<String>? = listOf("bug"),
        failToPass: List<TestSuite> = listOf(TestSuite("FailingTest", executionCommand = "mvn test -Dtest=FailingTest")),
        passToPass: List<TestSuite> = listOf(TestSuite("PassingTest")),
        dockerFileContent: String? = null,
        imageUrl: String? = null,
        postCloneScript: String? = null,
        postCloneScriptName: String? = null,
        url: String? = null,
        issueNumbers: List<String>? = null,
        createdAt: Instant = CREATED_AT,
    ) = TaskInstance(
        instanceId = instanceId,
        changeId = changeId,
        repo = REPO,
        baseCommit = BASE_COMMIT,
        patch = patch,
        testPatch = null,
        problemStatement = problemStatement,
        hintsText = null,
        tags = tags,
        createdAt = createdAt,
        issueNumbers = issueNumbers,
        failToPass = failToPass,
        passToPass = passToPass,
        dockerFileContent = dockerFileContent,
        imageUrl = imageUrl,
        postCloneScript = postCloneScript,
        postCloneScriptName = postCloneScriptName,
        url = url,
        isCommit = isCommit,
        status = TaskStatus.PENDING,
        httpUrl = URL,
        sshUrl = URL,
        version = null,
    )

    private fun orchestratorService() = OrchestratorService(
        runRepo = mockk(relaxed = true),
        batchRepo = mockk(relaxed = true),
        buildRepo = mockk(relaxed = true),
        collectionRepo = collectionRepo,
        configRepo = configRepo,
        taskInstanceRepo = taskInstanceRepo,
        executionValidationMemoryRepo = mockk(relaxed = true),
        teamCityClient = mockk(relaxed = true),
    )
}
