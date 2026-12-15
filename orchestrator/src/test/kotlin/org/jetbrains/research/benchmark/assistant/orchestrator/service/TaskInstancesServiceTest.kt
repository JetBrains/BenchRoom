package org.jetbrains.research.benchmark.assistant.orchestrator.service

import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.testCollection
import org.jetbrains.research.benchmark.assistant.orchestrator.createPresetFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.testCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.Page
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.*
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.research.benchmark.assistant.common.model.domain.Collection
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class TaskInstancesServiceTest {

    private lateinit var userRepo: UserRepository
    private lateinit var policy: VisibilityPolicy
    private lateinit var tester: CallerIdentity.User

    private lateinit var configRepo: ConfigRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var taskInstanceRepo: TaskInstanceRepository
    private lateinit var pipelineRunService: PipelineRunService

    companion object {
        private const val PRESET_NAME = "my-preset"
        private const val COLLECTION_TAG = "my-tag"
        private const val REPO = "test-owner/test-repo"
        private const val TASK_RUNNING_ID = "task-running"
        private const val TASK_PENDING_ID = "task-pending"
        private const val BASE_COMMIT = "base-sha"
        private const val PATCH = "diff --git a/Main.kt b/Main.kt"
        private const val PROBLEM = "Some problem"
        private const val URL = "https://github.com/"
        private const val DOCKER_FILE_CONTENT = "FROM openjdk:17"
        private const val IMAGE_URL = "ghcr.io/test/image:latest"
        private const val POST_CLONE_SCRIPT = "mvn install -DskipTests"
        private const val POST_CLONE_SCRIPT_NAME = "setup.sh"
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
        val buildRepo = BuildRepository(Dispatchers.IO)
        pipelineRunService = PipelineRunService(
            runRepo = mockk(relaxed = true),
            buildRepo = buildRepo,
            taskRepo = taskInstanceRepo,
        )
    }

    @Test
    fun `returns pending task instances for collection`() = runTest {
        val collection = createCollectionAndUpload(taskItem("task-1"), taskItem("task-2"))

        val result = pipelineRunService.getTaskInstancesByCollectionId(collection.id, policy.scopeFor(tester), page = Page.UNBOUNDED)

        assertEquals(2, result.size)
        assertEquals(setOf("task-1", "task-2"), result.map { it.instanceId }.toSet())
    }

    @Test
    fun `returns empty list when no pending task instances exist`() = runTest {
        val collection = createCollectionAndUpload()

        val result = pipelineRunService.getTaskInstancesByCollectionId(collection.id, policy.scopeFor(tester), page = Page.UNBOUNDED)

        assertEquals(emptyList(), result)
    }

    @Test
    fun `excludes non-pending task instances`() = runTest {
        val collection = createCollectionAndUpload(taskItem("task-pending"), taskItem("task-running"))
        val allPendingIds = taskInstanceRepo.findPendingIds(collection.id, Int.MAX_VALUE)
        val runningTaskId = allPendingIds.first()
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(listOf(runningTaskId) to "batch-1"),
            buildAssignments = emptyList(),
        )
        taskInstanceRepo.claimNextTaskInstance("batch-1", ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All)

        val result = pipelineRunService.getTaskInstancesByCollectionId(collection.id, policy.scopeFor(tester), status = TaskStatus.PENDING, page = Page.UNBOUNDED)

        assertEquals(1, result.size)
        result.single().also { assertEquals(TaskStatus.PENDING, it.status) }
    }

    @Test
    fun `returns empty list for unknown collection id`() = runTest {
        val result = pipelineRunService.getTaskInstancesByCollectionId("unknown-collection-id", policy.scopeFor(tester), page = Page.UNBOUNDED)

        assertEquals(emptyList(), result)
    }

    @Test
    fun `persists and retrieves environment fields`() = runTest {
        val item = taskItem("task-with-env").copy(
            dockerFileContent = DOCKER_FILE_CONTENT,
            imageUrl = IMAGE_URL,
            postCloneScript = POST_CLONE_SCRIPT,
            postCloneScriptName = POST_CLONE_SCRIPT_NAME,
        )
        val collection = createCollectionAndUpload(item)

        val result = pipelineRunService.getTaskInstancesByCollectionId(collection.id, policy.scopeFor(tester), page = Page.UNBOUNDED)

        assertEquals(1, result.size)
        result.single().also {
            assertEquals(DOCKER_FILE_CONTENT, it.dockerFileContent)
            assertEquals(IMAGE_URL, it.imageUrl)
            assertEquals(POST_CLONE_SCRIPT, it.postCloneScript)
            assertEquals(POST_CLONE_SCRIPT_NAME, it.postCloneScriptName)
        }
    }

    @Test
    fun `persists and retrieves dockerfile content without image url`() = runTest {
        val item = taskItem("task-with-dockerfile-only").copy(
            dockerFileContent = DOCKER_FILE_CONTENT,
        )
        val collection = createCollectionAndUpload(item)

        val result = pipelineRunService.getTaskInstancesByCollectionId(collection.id, policy.scopeFor(tester), page = Page.UNBOUNDED)

        assertEquals(1, result.size)
        result.single().also {
            assertEquals(DOCKER_FILE_CONTENT, it.dockerFileContent)
            assertEquals(null, it.imageUrl)
        }
    }

    @Test
    fun `returns task instances filtered by specified status`() = runTest {
        val collection = createCollectionAndUpload(taskItem(TASK_RUNNING_ID), taskItem(TASK_PENDING_ID))
        val allPendingIds = taskInstanceRepo.findPendingIds(collection.id, Int.MAX_VALUE)
        val runningTaskDbId = allPendingIds.first()
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(listOf(runningTaskDbId) to "batch-1"),
            buildAssignments = emptyList(),
        )
        taskInstanceRepo.claimNextTaskInstance("batch-1", ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All)

        val pendingResult = pipelineRunService.getTaskInstancesByCollectionId(collection.id, policy.scopeFor(tester), TaskStatus.PENDING, page = Page.UNBOUNDED)
        val runningResult = pipelineRunService.getTaskInstancesByCollectionId(collection.id, policy.scopeFor(tester), TaskStatus.RUNNING, page = Page.UNBOUNDED)

        assertEquals(1, pendingResult.size)
        assertEquals(TaskStatus.PENDING, pendingResult.single().status)
        assertEquals(1, runningResult.size)
        assertEquals(TaskStatus.RUNNING, runningResult.single().status)
    }

    @Test
    fun `counts a collection's task instances`() = runTest {
        val collection = createCollectionAndUpload(taskItem("task-1"), taskItem("task-2"))

        assertEquals(2, pipelineRunService.countTaskInstancesByCollectionId(collection.id, policy.scopeFor(tester)))
    }

    @Test
    fun `counts zero for an empty collection`() = runTest {
        val collection = createCollectionAndUpload()

        assertEquals(0, pipelineRunService.countTaskInstancesByCollectionId(collection.id, policy.scopeFor(tester)))
    }

    @Test
    fun `counts zero for an unknown collection id`() = runTest {
        assertEquals(0, pipelineRunService.countTaskInstancesByCollectionId("unknown-collection-id", policy.scopeFor(tester)))
    }

    @Test
    fun `collection count honours the status filter`() = runTest {
        val collection = createCollectionAndUpload(taskItem("task-pending"), taskItem("task-running"))
        claimOne(collection.id, batchId = "batch-count-1")

        val scope = policy.scopeFor(tester)
        assertEquals(1, pipelineRunService.countTaskInstancesByCollectionId(collection.id, scope, TaskStatus.PENDING))
        assertEquals(1, pipelineRunService.countTaskInstancesByCollectionId(collection.id, scope, TaskStatus.RUNNING))
        assertEquals(2, pipelineRunService.countTaskInstancesByCollectionId(collection.id, scope))
    }

    @Test
    fun `batch count only sees tasks assigned to that batch`() = runTest {
        val collection = createCollectionAndUpload(taskItem("task-1"), taskItem("task-2"))
        val assigned = taskInstanceRepo.findPendingIds(collection.id, 1)
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(assigned to "batch-1"),
            buildAssignments = emptyList(),
        )

        val scope = policy.scopeFor(tester)
        assertEquals(1, pipelineRunService.countTaskInstancesByBatchId("batch-1", scope, TaskStatus.PENDING))
        assertEquals(0, pipelineRunService.countTaskInstancesByBatchId("batch-unknown", scope, TaskStatus.PENDING))
    }

    @Test
    fun `count agrees with the number of instances actually returned`() = runTest {
        val collection = createCollectionAndUpload(taskItem("task-1"), taskItem("task-2"), taskItem("task-3"))
        claimOne(collection.id, batchId = "batch-count-2")

        val scope = policy.scopeFor(tester)
        for (status in listOf(null, TaskStatus.PENDING, TaskStatus.RUNNING)) {
            assertEquals(
                pipelineRunService.getTaskInstancesByCollectionId(collection.id, scope, status, page = Page.UNBOUNDED).size.toLong(),
                pipelineRunService.countTaskInstancesByCollectionId(collection.id, scope, status),
                "count disagrees with fetch for status=$status",
            )
        }
    }

    /** Moves one task from PENDING to RUNNING. */
    private suspend fun claimOne(collectionId: String, batchId: String) {
        val pending = taskInstanceRepo.findPendingIds(collectionId, 1)
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(pending to batchId),
            buildAssignments = emptyList(),
        )
        taskInstanceRepo.claimNextTaskInstance(batchId, ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All)
    }

    @Test
    fun `collection stats tally each status`() = runTest {
        val collection = createCollectionAndUpload(taskItem("task-1"), taskItem("task-2"), taskItem("task-3"))
        claimOne(collection.id, batchId = "batch-stats-1")

        val stats = pipelineRunService.taskInstanceStatsByCollectionId(collection.id, policy.scopeFor(tester))

        assertEquals(3, stats.total)
        assertEquals(2, stats.pending)
        assertEquals(1, stats.running)
        assertEquals(0, stats.success)
        assertEquals(0, stats.failed)
    }

    @Test
    fun `collection stats count distinct repositories`() = runTest {
        val collection = createCollectionAndUpload(
            taskItem("task-1").copy(repo = "owner/one"),
            taskItem("task-2").copy(repo = "owner/one"),
            taskItem("task-3").copy(repo = "owner/two"),
        )

        assertEquals(2, pipelineRunService.taskInstanceStatsByCollectionId(collection.id, policy.scopeFor(tester)).projects)
    }

    @Test
    fun `stats of an empty collection are all zero`() = runTest {
        val collection = createCollectionAndUpload()

        val stats = pipelineRunService.taskInstanceStatsByCollectionId(collection.id, policy.scopeFor(tester))

        assertEquals(0, stats.total)
        assertEquals(0, stats.projects)
    }

    @Test
    fun `batch stats only tally tasks in that batch`() = runTest {
        val collection = createCollectionAndUpload(taskItem("task-1"), taskItem("task-2"))
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(taskInstanceRepo.findPendingIds(collection.id, 1) to "batch-1"),
            buildAssignments = emptyList(),
        )

        val scope = policy.scopeFor(tester)
        assertEquals(1, pipelineRunService.taskInstanceStatsByBatchId("batch-1", scope).total)
        assertEquals(0, pipelineRunService.taskInstanceStatsByBatchId("batch-unknown", scope).total)
    }

    /** The tallies replace counting a fetched list, so they must agree with one. */
    @Test
    fun `stats agree with tallying the instances the fetch returns`() = runTest {
        val collection = createCollectionAndUpload(
            taskItem("task-1").copy(repo = "owner/one"),
            taskItem("task-2").copy(repo = "owner/two"),
            taskItem("task-3").copy(repo = "owner/two"),
        )
        claimOne(collection.id, batchId = "batch-stats-2")
        val scope = policy.scopeFor(tester)

        val stats = pipelineRunService.taskInstanceStatsByCollectionId(collection.id, scope)
        val fetched = pipelineRunService.getTaskInstancesByCollectionId(collection.id, scope, page = Page.UNBOUNDED)

        assertEquals(fetched.size.toLong(), stats.total)
        assertEquals(fetched.count { it.status == TaskStatus.PENDING }.toLong(), stats.pending)
        assertEquals(fetched.count { it.status == TaskStatus.RUNNING }.toLong(), stats.running)
        assertEquals(fetched.map { it.repo }.distinct().size.toLong(), stats.projects)
    }

    /** A task is one row however many related tables it joins to. */
    @Test
    fun `a mix of tasks with and without an environment yields one row each`() = runTest {
        val collection = createCollectionAndUpload(
            taskItem("task-1").copy(dockerFileContent = DOCKER_FILE_CONTENT, postCloneScript = POST_CLONE_SCRIPT),
            taskItem("task-2"),
            taskItem("task-3").copy(dockerFileContent = DOCKER_FILE_CONTENT, imageUrl = IMAGE_URL),
        )
        val scope = policy.scopeFor(tester)

        val fetched = pipelineRunService.getTaskInstancesByCollectionId(collection.id, scope, page = Page.UNBOUNDED)

        assertEquals(3, fetched.size)
        assertEquals(3, fetched.map { it.instanceId }.toSet().size)
        assertEquals(pipelineRunService.countTaskInstancesByCollectionId(collection.id, scope), fetched.size.toLong())
    }

    @Test
    fun `a task without an environment reports no environment fields`() = runTest {
        val collection = createCollectionAndUpload(taskItem("task-1"))

        val fetched = pipelineRunService
            .getTaskInstancesByCollectionId(collection.id, policy.scopeFor(tester), page = Page.UNBOUNDED)
            .single()

        assertEquals(null, fetched.dockerFileContent)
        assertEquals(null, fetched.imageUrl)
        assertEquals(null, fetched.postCloneScript)
        assertEquals(null, fetched.postCloneScriptName)
    }

    @Test
    fun `repository urls and base commit come back on every task`() = runTest {
        val collection = createCollectionAndUpload(taskItem("task-1"), taskItem("task-2"))

        val fetched = pipelineRunService
            .getTaskInstancesByCollectionId(collection.id, policy.scopeFor(tester), page = Page.UNBOUNDED)

        assertEquals(2, fetched.size)
        fetched.forEach {
            assertEquals(BASE_COMMIT, it.baseCommit)
            assertEquals(URL, it.httpUrl)
            assertEquals(URL, it.sshUrl)
        }
    }

    @Test
    fun `a claimed task carries its environment`() = runTest {
        val collection = createCollectionAndUpload(
            taskItem("task-1").copy(dockerFileContent = DOCKER_FILE_CONTENT, postCloneScript = POST_CLONE_SCRIPT),
        )
        taskInstanceRepo.assignBatchesAndBuilds(
            batchAssignments = listOf(taskInstanceRepo.findPendingIds(collection.id, 1) to "batch-claim"),
            buildAssignments = emptyList(),
        )

        val claimed = taskInstanceRepo.claimNextTaskInstance("batch-claim", ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All)

        assertEquals(DOCKER_FILE_CONTENT, claimed?.dockerFileContent)
        assertEquals(POST_CLONE_SCRIPT, claimed?.postCloneScript)
        assertEquals(BASE_COMMIT, claimed?.baseCommit)
    }

    private suspend fun createCollectionAndUpload(vararg items: TaskInstance): Collection {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        if (items.isNotEmpty()) {
            taskInstanceRepo.saveAll(collection.id, items.toList())
        }
        return collection
    }

    private fun taskItem(instanceId: String) = TaskInstance(
        instanceId = instanceId,
        changeId = instanceId.substringAfterLast("-"),
        repo = REPO,
        baseCommit = BASE_COMMIT,
        patch = PATCH,
        testPatch = null,
        problemStatement = PROBLEM,
        hintsText = null,
        tags = listOf("bug"),
        createdAt = CREATED_AT,
        issueNumbers = null,
        failToPass = listOf(TestSuite("FailingTest", executionCommand = "mvn test -Dtest=FailingTest")),
        passToPass = listOf(TestSuite("PassingTest")),
        dockerFileContent = null,
        postCloneScript = null,
        postCloneScriptName = null,
        url = null,
        isCommit = false,
        status = TaskStatus.PENDING,
        httpUrl = URL,
        sshUrl = URL,
        version = null,
    )
}
