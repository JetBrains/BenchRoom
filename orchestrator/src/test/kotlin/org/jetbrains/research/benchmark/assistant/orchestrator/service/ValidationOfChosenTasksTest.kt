package org.jetbrains.research.benchmark.assistant.orchestrator.service

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.research.benchmark.assistant.common.model.domain.*
import org.jetbrains.research.benchmark.assistant.orchestrator.*
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.StartedRun
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.ValidationTasks
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.toResponse
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.Page
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.*
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.PipelineRunsTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.TaskInstancesTable
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.TeamCityClient
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ValidationOfChosenTasksTest {

    private lateinit var policy: VisibilityPolicy
    private lateinit var alice: CallerIdentity.User
    private lateinit var bob: CallerIdentity.User
    private lateinit var configRepo: ConfigRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var runRepo: PipelineRunRepository
    private lateinit var taskInstanceRepo: TaskInstanceRepository
    private lateinit var memoryRepo: ExecutionValidationMemoryRepository
    private lateinit var teamCityClient: TeamCityClient
    private lateinit var service: OrchestratorService

    companion object {
        private const val PRESET_NAME = "my-preset"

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
        alice = runBlocking { testCaller(userRepo, "alice@example.com") }
        bob = runBlocking { testCaller(userRepo, "bob@example.com") }
        configRepo = ConfigRepository(Dispatchers.IO)
        collectionRepo = CollectionRepository(Dispatchers.IO)
        runRepo = PipelineRunRepository(Dispatchers.IO)
        taskInstanceRepo = TaskInstanceRepository(Dispatchers.IO)
        memoryRepo = ExecutionValidationMemoryRepository(Dispatchers.IO)
        teamCityClient = mockk()
        every { teamCityClient.buildConfigId } returns TEST_BUILD_CONFIG_ID
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } answers { "tc-${UUID.randomUUID()}" }
        service = OrchestratorService(
            runRepo = runRepo,
            batchRepo = ValidationBatchRepository(Dispatchers.IO),
            buildRepo = BuildRepository(Dispatchers.IO),
            collectionRepo = collectionRepo,
            configRepo = configRepo,
            taskInstanceRepo = taskInstanceRepo,
            executionValidationMemoryRepo = memoryRepo,
            teamCityClient = teamCityClient,
        )
    }

    @Test
    fun `a run over chosen tasks validates exactly those`() = runTest {
        val collectionId = aliceCollectionWithTasks(count = 5)

        val run = startedRun(validate(alice, collectionId, task(2), task(4)))

        assertEquals(setOf(task(2), task(4)), tasksOf(run))
        assertEquals(3, taskInstanceRepo.findPendingIds(collectionId, Int.MAX_VALUE).size, "the tasks not chosen stay for another run")
        assertEquals(2, runRepo.findById(run.pipelineRunId, OwnerScope.All)?.parameters?.validationParameters?.maxTasksToValidate)
        assertNull(run.toResponse().message)
    }

    @Test
    fun `chosen tasks are split over the builds asked for`() = runTest {
        val collectionId = aliceCollectionWithTasks(count = 4)

        val run = startedRun(validate(alice, collectionId, task(1), task(2), task(3), task(4), builds = 2))

        assertEquals(2, run.launchedBuildIds.size)
        assertEquals(setOf(task(1), task(2), task(3), task(4)), tasksOf(run))
    }

    @Test
    fun `a chosen task another run holds is skipped, and the run says so`() = runTest {
        val collectionId = aliceCollectionWithTasks(count = 3)
        val first = startedRun(validate(alice, collectionId, task(1)))

        val second = startedRun(validate(alice, collectionId, task(1), task(2), task(3)))

        assertEquals(setOf(task(1)), tasksOf(first))
        assertEquals(setOf(task(2), task(3)), tasksOf(second))
        assertContains(assertNotNull(second.toResponse().message), "1 of the 3 chosen tasks were skipped")
    }

    @Test
    fun `a chosen task validated already is skipped`() = runTest {
        val collectionId = aliceCollectionWithTasks(count = 2)
        arrangeTaskStatus(collectionId, task(1), TaskStatus.FAILED)

        val run = startedRun(validate(alice, collectionId, task(1), task(2)))

        assertEquals(setOf(task(2)), tasksOf(run))
        assertContains(assertNotNull(run.toResponse().message), "1 of the 2 chosen tasks were skipped")
    }

    @Test
    fun `when no chosen task is left the start is refused as a conflict, and no run is kept`() = runTest {
        val collectionId = aliceCollectionWithTasks(count = 2)
        startedRun(validate(alice, collectionId, task(1)))
        arrangeTaskStatus(collectionId, task(2), TaskStatus.SUCCESS)

        val result = validate(alice, collectionId, task(1), task(2))

        val error = assertIs<ServiceResult.Error>(result)
        assertEquals(ErrorKind.Conflict, error.kind)
        assertContains(error.message, "None of the 2 chosen tasks")
        assertEquals(1, transaction { PipelineRunsTable.selectAll().count() }, "only the first run exists")
        coVerify(exactly = 1) { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) }
    }

    @Test
    fun `a chosen task the dataset does not hold fails the whole request`() = runTest {
        val collectionId = aliceCollectionWithTasks(count = 2)
        val otherCollectionId = aliceCollectionWithTasks(count = 1, tag = "other-tag")

        val result = validate(alice, collectionId, task(1), task(1, tag = "other-tag"), "never-collected")

        val error = assertIs<ServiceResult.Error>(result)
        assertEquals(ErrorKind.Invalid, error.kind)
        assertContains(error.message, "2 of the chosen tasks are not in dataset 'my-tag'")
        assertTrue(transaction { TaskInstancesTable.selectAll().where { TaskInstancesTable.batchId.isNotNull() }.empty() })
        assertEquals(0, transaction { PipelineRunsTable.selectAll().count() })
        assertEquals(1, taskInstanceRepo.findPendingIds(otherCollectionId, Int.MAX_VALUE).size)
    }

    @Test
    fun `chosen tasks of another user's dataset are not found`() = runTest {
        val collectionId = aliceCollectionWithTasks(count = 1)

        val result = validate(bob, collectionId, task(1))

        assertEquals(ErrorKind.NotFound, assertIs<ServiceResult.Error>(result).kind)
        assertEquals(1, taskInstanceRepo.findPendingIds(collectionId, Int.MAX_VALUE).size)
    }

    @Test
    fun `a choice of no task, or of more than one run may validate, is rejected`() = runTest {
        val collectionId = aliceCollectionWithTasks(count = 1)
        val tooMany = (1..BatchLimits.STANDARD.maxTasksPerRun + 1).map { task(it) }

        assertEquals(ErrorKind.Invalid, assertIs<ServiceResult.Error>(validate(alice, collectionId)).kind)
        assertEquals(ErrorKind.Invalid, assertIs<ServiceResult.Error>(validate(alice, collectionId, *tooMany.toTypedArray())).kind)
    }

    @Test
    fun `a chosen task accepted before is completed from that acceptance, and a task not chosen is left alone`() = runTest {
        val collectionId = aliceCollectionWithTasks(count = 3)
        shareAcceptance(testAcceptedOutcome(task(1)))
        shareAcceptance(testAcceptedOutcome(task(2)))

        val run = startedRun(validate(alice, collectionId, task(1), task(3)))

        val statuses = taskInstanceRepo.findByCollectionId(collectionId, OwnerScope.All, page = Page.UNBOUNDED).associate { it.instanceId to it.status }
        assertEquals(mapOf(task(1) to TaskStatus.SUCCESS, task(2) to TaskStatus.PENDING, task(3) to TaskStatus.PENDING), statuses)
        assertEquals(setOf(task(3)), tasksOf(run))
        val message = assertNotNull(run.toResponse().message)
        assertContains(message, "1 out of 2 tasks were already accepted")
        assertFalse("skipped" in message, "a reused task is not a skipped one")
    }

    private suspend fun validate(
        caller: CallerIdentity.User,
        collectionId: String,
        vararg taskInstanceIds: String,
        builds: Int? = null,
    ): ServiceResult<StartedRun> = service.startValidation(
        user = caller,
        scope = policy.scopeFor(caller),
        params = PipelineRunParameters(
            presetName = PRESET_NAME,
            searchParameters = null,
            validationParameters = ValidationTasks.Chosen(taskInstanceIds.toList()).toValidationParameters(maxParallelTeamCityBuilds = builds),
            specificCommitHashes = emptyList(),
            specificPrNumbers = emptyList(),
            specificRepoIdentifiers = emptyList(),
        ),
        collectionId = collectionId,
        envParameters = TEST_ENV_PARAMETERS,
    )

    private fun startedRun(result: ServiceResult<StartedRun>): StartedRun = assertIs<ServiceResult.Success<StartedRun>>(result).value

    private fun tasksOf(run: StartedRun): Set<String> = transaction {
        run.batchIds.flatMapTo(mutableSetOf()) { batchId ->
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.batchId eq batchId }
                .map { it[TaskInstancesTable.taskInstanceId] }
        }
    }

    private suspend fun aliceCollectionWithTasks(count: Int, tag: String = "my-tag"): String {
        if (configRepo.findPresetByName(PRESET_NAME, policy.scopeFor(alice)) == null) {
            configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = alice.id, ownerEmail = alice.email)
        }
        val collection = collectionRepo.testCollection(tag, alice)
        taskInstanceRepo.saveAll(collection.id, (1..count).map { i -> taskInstance(task(i, tag), prNumber = i) })
        return collection.id
    }

    private fun task(i: Int, tag: String = "my-tag") = "$tag-task-$i"

    private fun taskInstance(instanceId: String, prNumber: Int) = TaskInstance(
        instanceId = instanceId,
        changeId = prNumber.toString(),
        repo = "test-owner/test-repo",
        baseCommit = "abc123",
        patch = "diff --git a/file.kt b/file.kt",
        problemStatement = "Test problem statement",
        createdAt = Instant.parse("2024-01-01T00:00:00Z"),
        isCommit = false,
        status = TaskStatus.PENDING,
        version = null,
    )
}
