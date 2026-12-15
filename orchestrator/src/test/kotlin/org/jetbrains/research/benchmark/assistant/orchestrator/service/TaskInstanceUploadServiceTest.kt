package org.jetbrains.research.benchmark.assistant.orchestrator.service

import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.createPresetFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.testCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.testCollection
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.Page
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.UserRepository

import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.research.benchmark.assistant.common.model.domain.PipelineRunParameters
import org.jetbrains.research.benchmark.assistant.common.model.domain.SearchParameters
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RunType
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.common.model.domain.Collection
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.request.UploadTaskInstancesRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.uploadTaskInstancesFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.CollectionRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.CommitsTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.ConfigRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.PipelineRunsTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.PullRequestsTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.PipelineRunRepository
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
import kotlin.test.assertTrue
import kotlin.time.Instant

class TaskInstanceUploadServiceTest {

    private lateinit var userRepo: UserRepository
    private lateinit var policy: VisibilityPolicy
    private lateinit var tester: CallerIdentity.User

    private lateinit var configRepo: ConfigRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var taskInstanceRepo: TaskInstanceRepository
    private lateinit var runRepo: PipelineRunRepository
    private lateinit var service: OrchestratorService

    companion object {
        private const val PRESET_NAME = "my-preset"
        private const val COLLECTION_TAG = "my-tag"
        private const val INSTANCE_ID_PR = "task-pr-7"
        private const val INSTANCE_ID_COMMIT = "task-commit"
        private const val INSTANCE_ID_DUPLICATE = "duplicate-task"
        private const val BATCH_ID = "batch-001"
        private const val REPO = "test-owner/test-repo"
        private const val HTTP_URL = "https://github.com/test-owner/test-repo"
        private const val SSH_URL = "git@github.com:test-owner/test-repo.git"
        private const val BASE_COMMIT = "base-sha"
        private const val CODE_PATCH = "diff --git a/Main.kt b/Main.kt"
        private const val TEST_PATCH = "diff --git a/MainTest.kt b/MainTest.kt"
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
        runRepo = PipelineRunRepository(Dispatchers.IO)
        service = orchestratorService()
    }

    @Test
    fun `upload task instances rejects unknown collection id`() = runTest {
        val result = service.uploadTaskInstancesFromRequest(uploadRequest(collectionId = "missing-id"), policy.scopeFor(tester))

        assertIs<ServiceResult.Error>(result)
        val tasks = transaction { TaskInstancesTable.selectAll().toList() }
        assertTrue(tasks.isEmpty())
    }

    @Test
    fun `upload task instances stores pull request task data`() = runTest {
        val collection = createCollection()
        val taskItem = taskItem(
            instanceId = INSTANCE_ID_PR,
            isCommit = false,
        )

        val request = uploadRequest(
            collectionId = collection.id,
            taskItem
        )

        val result = service.uploadTaskInstancesFromRequest(request, policy.scopeFor(tester))

        assertIs<ServiceResult.Success<Int>>(result)
        assertEquals(1, result.value)

        val storedTask = taskInstanceRepo.findByTaskInstanceId(INSTANCE_ID_PR, OwnerScope.All)
        assertNotNull(storedTask)
        assertEquals(REPO, storedTask.repo)
        assertEquals(BASE_COMMIT, storedTask.baseCommit)
        assertEquals(CODE_PATCH, storedTask.patch)
        assertEquals(TEST_PATCH, storedTask.testPatch)
        assertEquals(listOf("ISSUE-1", "ISSUE-2"), storedTask.issueNumbers)
        assertEquals(listOf("bug", "regression"), storedTask.tags)
        assertEquals(listOf(TestSuite("FailingTest", executionCommand = "mvn test -Dtest=FailingTest")), storedTask.failToPass)
        assertEquals(listOf(TestSuite("PassingTest")), storedTask.passToPass)

        val row = taskRow(INSTANCE_ID_PR)
        assertEquals(TaskStatus.PENDING.name, row[TaskInstancesTable.status])
        assertNotNull(row[TaskInstancesTable.pullRequestId])
        assertNull(row[TaskInstancesTable.commitId])
    }

    @Test
    fun `a task without linked issues reads back as an empty list, not null`() = runTest {
        val collection = createCollection()
        val request = uploadRequest(collectionId = collection.id, taskItem(instanceId = INSTANCE_ID_PR, issueNumbers = emptyList()))

        assertIs<ServiceResult.Success<Int>>(service.uploadTaskInstancesFromRequest(request, policy.scopeFor(tester)))

        assertEquals(emptyList(), taskInstanceRepo.findByTaskInstanceId(INSTANCE_ID_PR, OwnerScope.All)?.issueNumbers)
        taskInstanceRepo.assignBatchesAndBuilds(listOf(taskInstanceRepo.findPendingIds(collection.id, Int.MAX_VALUE) to "batch"), buildAssignments = emptyList())
        assertEquals(
            emptyList(),
            taskInstanceRepo.claimNextTaskInstance("batch", ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All)?.issueNumbers,
        )
    }

    @Test
    fun `upload task instances stores commit task data`() = runTest {
        val collection = createCollection()
        val result = service.uploadTaskInstancesFromRequest(uploadRequest(
            collectionId = collection.id,
            taskItem(
                instanceId = INSTANCE_ID_COMMIT,
                isCommit = true,
            )
        ), policy.scopeFor(tester))

        assertIs<ServiceResult.Success<Int>>(result)
        assertEquals(1, result.value)

        val storedTask = taskInstanceRepo.findByTaskInstanceId(INSTANCE_ID_COMMIT, OwnerScope.All)
        assertNotNull(storedTask)
        assertEquals(true, storedTask.isCommit)

        val row = taskRow(INSTANCE_ID_COMMIT)
        assertNotNull(row[TaskInstancesTable.commitId])
        assertNull(row[TaskInstancesTable.pullRequestId])
    }

    @Test
    fun `upload task instances stores setup scripts correctly`() = runTest {
        val collection = createCollection()
        val request = uploadRequest(
            collectionId = collection.id,
            taskItem(
                instanceId = "task-setup",
                dockerFileContent = "FROM ubuntu:22.04\nRUN apt-get update",
                imageUrl = "task-setup",
                postCloneScript = "echo hello",
                postCloneScriptName = "setup.sh",
            )
        )

        service.uploadTaskInstancesFromRequest(request, policy.scopeFor(tester))

        val storedTask = taskInstanceRepo.findByTaskInstanceId("task-setup", OwnerScope.All)
        assertNotNull(storedTask)
        assertEquals("FROM ubuntu:22.04\nRUN apt-get update", storedTask.dockerFileContent)
        assertEquals("echo hello", storedTask.postCloneScript)
        assertEquals("setup.sh", storedTask.postCloneScriptName)
    }

    @Test
    fun `upload task instances stores repository url correctly`() = runTest {
        val collection = createCollection()
        val request = uploadRequest(
            collectionId = collection.id,
            taskItem(instanceId = "task-url", url = "https://github.com/test-owner/test-repo")
        )

        service.uploadTaskInstancesFromRequest(request, policy.scopeFor(tester))

        val storedTask = taskInstanceRepo.findByTaskInstanceId("task-url", OwnerScope.All)
        assertNotNull(storedTask)
        assertEquals("https://github.com/test-owner/test-repo", storedTask.url)
    }

    @Test
    fun `upload task instances stores and retrieves httpUrl and sshUrl`() = runTest {
        val collection = createCollection()
        val request = uploadRequest(
            collectionId = collection.id,
            taskItem(instanceId = "task-repo-urls", httpUrl = HTTP_URL, sshUrl = SSH_URL)
        )

        service.uploadTaskInstancesFromRequest(request, policy.scopeFor(tester))

        val storedTask = taskInstanceRepo.findByTaskInstanceId("task-repo-urls", OwnerScope.All)
        assertNotNull(storedTask)
        assertEquals(HTTP_URL, storedTask.httpUrl)
        assertEquals(SSH_URL, storedTask.sshUrl)
    }

    @Test
    fun `upload task instances stores null httpUrl and sshUrl when not provided`() = runTest {
        val collection = createCollection()
        val request = uploadRequest(
            collectionId = collection.id,
            taskItem(instanceId = "task-no-repo-urls", httpUrl = null, sshUrl = null)
        )

        service.uploadTaskInstancesFromRequest(request, policy.scopeFor(tester))

        val storedTask = taskInstanceRepo.findByTaskInstanceId("task-no-repo-urls", OwnerScope.All)
        assertNotNull(storedTask)
        assertNull(storedTask.httpUrl)
        assertNull(storedTask.sshUrl)
    }

    @Test
    fun `upload task instances stores test suites with execution commands`() = runTest {
        val collection = createCollection()
        val request =

        service.uploadTaskInstancesFromRequest(uploadRequest(
            collectionId = collection.id,
            taskItem(
                instanceId = "task-commands",
                failToPass = listOf(TestSuite("TestA", executionCommand = "mvn test -Dtest=TestA")),
                passToPass = listOf(TestSuite("TestB")),
            )
        ), policy.scopeFor(tester))

        val storedTask = taskInstanceRepo.findByTaskInstanceId("task-commands", OwnerScope.All)
        assertNotNull(storedTask)
        assertEquals(
            listOf(TestSuite("TestA", executionCommand = "mvn test -Dtest=TestA")),
            storedTask.failToPass,
        )
        assertEquals(
            listOf(TestSuite("TestB")),
            storedTask.passToPass,
        )
    }

    @Test
    fun `upload task instances populates CommitsTable for commit task`() = runTest {
        val collection = createCollection()
        service.uploadTaskInstancesFromRequest(uploadRequest(
            collectionId = collection.id,
            taskItem(instanceId = INSTANCE_ID_COMMIT, isCommit = true)
        ), policy.scopeFor(tester))

        val commits = transaction {
            CommitsTable.selectAll()
                .where { CommitsTable.repo eq REPO }
                .toList()
        }
        assertEquals(1, commits.size)
        assertEquals(BASE_COMMIT, commits.single()[CommitsTable.sha])
        assertEquals(REPO, commits.single()[CommitsTable.repo])
    }

    @Test
    fun `upload task instances populates PullRequestsTable for PR task`() = runTest {
        val collection = createCollection()
        service.uploadTaskInstancesFromRequest(uploadRequest(
            collectionId = collection.id,
            taskItem(instanceId = INSTANCE_ID_PR, isCommit = false)
        ), policy.scopeFor(tester))

        val pullRequests = transaction {
            PullRequestsTable.selectAll()
                .where { PullRequestsTable.repo eq REPO }
                .toList()
        }
        assertEquals(1, pullRequests.size)
        assertEquals(REPO, pullRequests.single()[PullRequestsTable.repo])
    }

    @Test
    fun `upload task instances stores the environment`() = runTest {
        val collection = createCollection()
        service.uploadTaskInstancesFromRequest(uploadRequest(
            collectionId = collection.id,
            taskItem(
                instanceId = "task-setup-table",
                dockerFileContent = "FROM ubuntu:22.04",
                imageUrl = "task-setup-table",
                postCloneScript = "echo setup",
                postCloneScriptName = "setup.sh",
            )
        ), policy.scopeFor(tester))

        val row = taskRow("task-setup-table")
        assertEquals("FROM ubuntu:22.04", row[TaskInstancesTable.dockerFileContent])
        assertEquals("task-setup-table", row[TaskInstancesTable.imageUrl])
        assertEquals("echo setup", row[TaskInstancesTable.postCloneScript])
        assertEquals("setup.sh", row[TaskInstancesTable.postCloneScriptName])
    }

    @Test
    fun `upload task instances keeps a task the collection already holds`() = runTest {
        val collection = createCollection()
        val request = uploadRequest(
            collectionId = collection.id,
            taskItem(instanceId = INSTANCE_ID_DUPLICATE)
        )

        val firstResult = service.uploadTaskInstancesFromRequest(request, policy.scopeFor(tester))
        val secondResult = service.uploadTaskInstancesFromRequest(request, policy.scopeFor(tester))

        assertIs<ServiceResult.Success<Int>>(firstResult)
        assertEquals(1, firstResult.value)
        // Succeeds, so that a write retried after its response was lost does not fail the worker.
        assertIs<ServiceResult.Success<Int>>(secondResult)
        assertEquals(0, secondResult.value)

        val tasks = transaction { TaskInstancesTable.selectAll().toList() }
        assertEquals(1, tasks.size)
    }

    @Test
    fun `the same task is stored for each collection that collects it`() = runTest {
        val collection = createCollection()
        val other = collectionRepo.testCollection("other-tag", tester).id

        service.uploadTaskInstancesFromRequest(
            uploadRequest(collection.id, taskItem(instanceId = INSTANCE_ID_PR, problemStatement = "first")),
            policy.scopeFor(tester),
        )
        val result = service.uploadTaskInstancesFromRequest(
            uploadRequest(other, taskItem(instanceId = INSTANCE_ID_PR, problemStatement = "second")),
            policy.scopeFor(tester),
        )

        assertEquals(ServiceResult.Success(1), result)
        val statements = transaction {
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.taskInstanceId eq INSTANCE_ID_PR }
                .map { it[TaskInstancesTable.problemStatement] }
        }
        assertEquals(setOf("first", "second"), statements.toSet())
    }

    @Test
    fun `a task the collection holds is kept as it is`() = runTest {
        val collectionId = createCollection().id
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(instanceId = INSTANCE_ID_PR, problemStatement = "old")))
        arrangeTaskStatus(collectionId, INSTANCE_ID_PR, TaskStatus.SUCCESS)

        val result = service.uploadTaskInstancesFromRequest(
            uploadRequest(collectionId, taskItem(instanceId = INSTANCE_ID_PR, problemStatement = "new")),
            policy.scopeFor(tester),
        )

        assertEquals(ServiceResult.Success(0), result)
        assertEquals("old", taskRow(INSTANCE_ID_PR)[TaskInstancesTable.problemStatement])
        assertEquals(TaskStatus.SUCCESS.name, taskRow(INSTANCE_ID_PR)[TaskInstancesTable.status])
    }

    @Test
    fun `a task removed from the collection is collected again by the next upload`() = runTest {
        val collectionId = createCollection().id
        taskInstanceRepo.saveAll(collectionId, listOf(taskItem(instanceId = INSTANCE_ID_PR, problemStatement = "old")))
        taskInstanceRepo.deleteTaskInstance(collectionId, INSTANCE_ID_PR)

        val result = service.uploadTaskInstancesFromRequest(
            uploadRequest(collectionId, taskItem(instanceId = INSTANCE_ID_PR, problemStatement = "new")),
            policy.scopeFor(tester),
        )

        assertEquals(ServiceResult.Success(1), result)
        assertEquals("new", taskRow(INSTANCE_ID_PR)[TaskInstancesTable.problemStatement])
    }

    @Test
    fun `find by batch id returns empty list when no tasks assigned to batch`() = runTest {
        val tasks = taskInstanceRepo.findByBatchId(BATCH_ID, scope = OwnerScope.All, page = Page.UNBOUNDED)

        assertTrue(tasks.isEmpty())
    }

    @Test
    fun `find by batch id returns tasks assigned to that batch`() = runTest {
        val collection = createCollection()
        service.uploadTaskInstancesFromRequest(uploadRequest(
            collectionId = collection.id,
            taskItem(instanceId = INSTANCE_ID_PR)
        ), policy.scopeFor(tester))
        val taskId = taskRow(INSTANCE_ID_PR)[TaskInstancesTable.id]
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(listOf(taskId) to BATCH_ID),
            buildAssignments = emptyList(),
        )

        val tasks = taskInstanceRepo.findByBatchId(BATCH_ID, scope = OwnerScope.All, page = Page.UNBOUNDED)

        assertEquals(1, tasks.size)
        assertIs<TaskInstance>(tasks.single())
        assertEquals(INSTANCE_ID_PR, tasks.single().instanceId)
    }

    @Test
    fun `find by batch id does not return tasks assigned to a different batch`() = runTest {
        val collection = createCollection()
        service.uploadTaskInstancesFromRequest(uploadRequest(
            collectionId = collection.id,
            taskItem(instanceId = INSTANCE_ID_PR),
            taskItem(instanceId = INSTANCE_ID_COMMIT, isCommit = true),
        ), policy.scopeFor(tester))
        val taskId = taskRow(INSTANCE_ID_PR)[TaskInstancesTable.id]
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(listOf(taskId) to BATCH_ID),
            buildAssignments = emptyList(),
        )

        val tasks = taskInstanceRepo.findByBatchId(BATCH_ID, scope = OwnerScope.All, page = Page.UNBOUNDED)

        assertEquals(1, tasks.size)
        assertEquals(INSTANCE_ID_PR, tasks.single().instanceId)
    }

    @Test
    fun `find by batch id returns correct task fields`() = runTest {
        val collection = createCollection()
        service.uploadTaskInstancesFromRequest(uploadRequest(
            collectionId = collection.id,
            taskItem(instanceId = INSTANCE_ID_PR)
        ), policy.scopeFor(tester))
        val taskId = taskRow(INSTANCE_ID_PR)[TaskInstancesTable.id]
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(listOf(taskId) to BATCH_ID),
            buildAssignments = emptyList(),
        )

        val item = taskInstanceRepo.findByBatchId(BATCH_ID, scope = OwnerScope.All, page = Page.UNBOUNDED).single()

        assertEquals(REPO, item.repo)
        assertEquals(BASE_COMMIT, item.baseCommit)
        assertEquals(CODE_PATCH, item.patch)
        assertEquals(TEST_PATCH, item.testPatch)
    }

    @Test
    fun `tasks uploaded by a search run are listed for that run, not the rest of its dataset`() = runTest {
        val collection = createCollection()
        val runId = createSearchRun(collection.id)
        service.uploadTaskInstancesFromRequest(uploadRequest(collection.id, taskItem("found-by-run")).copy(searchRunId = runId), policy.scopeFor(tester))
        service.uploadTaskInstancesFromRequest(uploadRequest(collection.id, taskItem("found-elsewhere")), policy.scopeFor(tester))

        val found = taskInstanceRepo.summariesBySearchRunId(runId, OwnerScope.All, status = null, page = Page.UNBOUNDED)

        assertEquals(listOf("found-by-run"), found.map { it.instanceId })
        assertEquals(1, taskInstanceRepo.statsBySearchRunId(runId, OwnerScope.All).total)
    }

    @Test
    fun `a task a search run uploads again stays credited to the run that found it first`() = runTest {
        val collection = createCollection()
        val first = createSearchRun(collection.id)
        val second = createSearchRun(collection.id)
        service.uploadTaskInstancesFromRequest(uploadRequest(collection.id, taskItem("shared")).copy(searchRunId = first), policy.scopeFor(tester))

        service.uploadTaskInstancesFromRequest(
            uploadRequest(collection.id, taskItem("shared"), taskItem("new")).copy(searchRunId = second),
            policy.scopeFor(tester),
        )

        assertEquals(listOf("shared"), foundBy(first))
        assertEquals(listOf("new"), foundBy(second))
    }

    @Test
    fun `upload rejects a search run that writes to another collection`() = runTest {
        val collection = createCollection()
        val other = collectionRepo.createIfTagFree(tag = "other-tag", ownerId = tester.id, ownerEmail = tester.email)!!
        val runId = createSearchRun(other.id)

        val result = service.uploadTaskInstancesFromRequest(
            uploadRequest(collection.id, taskItem(INSTANCE_ID_PR)).copy(searchRunId = runId),
            policy.scopeFor(tester),
        )

        assertIs<ServiceResult.Error>(result)
        assertEquals(ErrorKind.Invalid, result.kind)
        assertNull(taskInstanceRepo.findByTaskInstanceId(INSTANCE_ID_PR, OwnerScope.All))
    }

    @Test
    fun `upload rejects an unknown search run`() = runTest {
        val collection = createCollection()

        val result = service.uploadTaskInstancesFromRequest(
            uploadRequest(collection.id, taskItem(INSTANCE_ID_PR)).copy(searchRunId = "missing-run"),
            policy.scopeFor(tester),
        )

        assertIs<ServiceResult.Error>(result)
        assertEquals(ErrorKind.NotFound, result.kind)
        assertNull(taskInstanceRepo.findByTaskInstanceId(INSTANCE_ID_PR, OwnerScope.All))
    }

    @Test
    fun `a search run that does not track its found tasks still uploads them, without being credited`() = runTest {
        val collection = createCollection()
        val runId = createSearchRun(collection.id)
        arrangeNotTrackingFoundTasks(runId)

        val result = service.uploadTaskInstancesFromRequest(
            uploadRequest(collection.id, taskItem(INSTANCE_ID_PR)).copy(searchRunId = runId),
            policy.scopeFor(tester),
        )

        assertEquals(ServiceResult.Success(1), result)
        assertNotNull(taskInstanceRepo.findByTaskInstanceId(INSTANCE_ID_PR, OwnerScope.All))
        assertEquals(emptyList(), foundBy(runId))
    }

    private fun arrangeNotTrackingFoundTasks(runId: String) {
        transaction {
            PipelineRunsTable.update({ PipelineRunsTable.id eq runId }) { it[tracksFoundTasks] = false }
        }
    }

    private suspend fun foundBy(runId: String) =
        taskInstanceRepo.summariesBySearchRunId(runId, OwnerScope.All, status = null, page = Page.UNBOUNDED).map { it.instanceId }

    private suspend fun createSearchRun(collectionId: String): String = runRepo.createNewRun(
        params = PipelineRunParameters(
            presetName = PRESET_NAME,
            searchParameters = SearchParameters(maxTasksToFind = 10),
            validationParameters = null,
        ),
        collectionId = collectionId,
        configId = configRepo.findPresetByName(PRESET_NAME, OwnerScope.All)!!.id,
        runType = RunType.SEARCH,
        ownerId = tester.id,
    )

    private suspend fun createCollection(): Collection {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        return collectionRepo.createIfTagFree(tag = COLLECTION_TAG, ownerId = tester.id, ownerEmail = tester.email)!!
    }

    private fun taskRow(instanceId: String) = transaction {
        TaskInstancesTable.selectAll()
            .where { TaskInstancesTable.taskInstanceId eq instanceId }
            .single()
    }

    private fun uploadRequest(
        collectionId: String,
        vararg items: TaskInstance,
    ) = UploadTaskInstancesRequest(
        collectionId = collectionId,
        items = items.toList().ifEmpty { listOf(taskItem()) },
    )

    private fun taskItem(
        instanceId: String = "task-pr-1",
        changeId: String = instanceId.substringAfterLast("-"),
        isCommit: Boolean = false,
        dockerFileContent: String? = null,
        imageUrl: String? = null,
        postCloneScript: String? = null,
        postCloneScriptName: String? = null,
        url: String? = null,
        httpUrl: String? = HTTP_URL,
        sshUrl: String? = SSH_URL,
        failToPass: List<TestSuite> = listOf(TestSuite("FailingTest", executionCommand = "mvn test -Dtest=FailingTest")),
        passToPass: List<TestSuite> = listOf(TestSuite("PassingTest")),
        issueNumbers: List<String> = listOf("ISSUE-1", "ISSUE-2"),
        problemStatement: String = "Fix the failing behavior",
    ) = TaskInstance(
        instanceId = instanceId,
        changeId = changeId,
        repo = REPO,
        baseCommit = BASE_COMMIT,
        patch = CODE_PATCH,
        testPatch = TEST_PATCH,
        problemStatement = problemStatement,
        hintsText = "Look at Main.kt",
        tags = listOf("bug", "regression"),
        createdAt = CREATED_AT,
        issueNumbers = issueNumbers,
        failToPass = failToPass,
        passToPass = passToPass,
        dockerFileContent = dockerFileContent,
        imageUrl = imageUrl,
        postCloneScript = postCloneScript,
        postCloneScriptName = postCloneScriptName,
        url = url,
        httpUrl = httpUrl,
        sshUrl = sshUrl,
        isCommit = isCommit,
        status = TaskStatus.PENDING,
        version = null,
    )

    private fun orchestratorService() = OrchestratorService(
        runRepo = runRepo,
        batchRepo = mockk(relaxed = true),
        buildRepo = mockk(relaxed = true),
        collectionRepo = collectionRepo,
        configRepo = configRepo,
        taskInstanceRepo = taskInstanceRepo,
        executionValidationMemoryRepo = mockk(relaxed = true),
        teamCityClient = mockk(relaxed = true),
    )
}
