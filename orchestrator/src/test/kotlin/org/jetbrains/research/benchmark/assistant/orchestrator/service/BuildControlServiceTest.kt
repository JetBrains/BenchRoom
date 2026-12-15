package org.jetbrains.research.benchmark.assistant.orchestrator.service

import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage

import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import org.jetbrains.research.benchmark.assistant.common.model.domain.PipelineRunParameters
import org.jetbrains.research.benchmark.assistant.common.model.domain.SearchParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.orchestrator.TEST_ENV_PARAMETERS
import org.jetbrains.research.benchmark.assistant.orchestrator.arrangeTaskStatus
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.createPresetFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.StartedRun
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.CollectionTarget
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.Page
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.Build
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.*
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.BuildsTable
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.FakeTeamCityClient
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.TeamCityBuild
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.TeamCityWebhookEvent
import org.jetbrains.research.benchmark.assistant.orchestrator.testCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.testCollection
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.testCacheHousekeepingConfig
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class BuildControlServiceTest {

    private lateinit var tester: CallerIdentity.User
    private lateinit var scope: OwnerScope
    private lateinit var runRepo: PipelineRunRepository
    private lateinit var buildRepo: BuildRepository
    private lateinit var taskRepo: TaskInstanceRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var teamCity: FakeTeamCityClient
    private lateinit var orchestrator: OrchestratorService
    private lateinit var runService: PipelineRunService
    private lateinit var service: BuildControlService

    companion object {
        private const val COLLECTION_TAG = "dataset"
        private const val CACHE_PRESET = "cache-housekeeping"
        private const val BUILD_1 = "101"
        private val REPORT = buildJsonObject { put("baseImage", buildJsonObject { put("isDockerInDocker", false) }) }
        private const val BUILD_2 = "102"
        private const val BUILD_3 = "103"

        @JvmStatic
        @BeforeAll
        fun setUpDatabase() {
            Database.connect(SingleConnectionDataSource())
        }
    }

    @BeforeEach
    fun setUp() {
        resetDatabase()
        val io = Dispatchers.IO
        val userRepo = UserRepository(io)
        val configRepo = ConfigRepository(io)
        runRepo = PipelineRunRepository(io)
        buildRepo = BuildRepository(io)
        taskRepo = TaskInstanceRepository(io)
        collectionRepo = CollectionRepository(io)
        teamCity = FakeTeamCityClient()
        val tracker = BuildStateTracker(buildRepo, taskRepo)
        orchestrator = OrchestratorService(
            runRepo = runRepo,
            batchRepo = ValidationBatchRepository(io),
            buildRepo = buildRepo,
            collectionRepo = collectionRepo,
            configRepo = configRepo,
            taskInstanceRepo = taskRepo,
            executionValidationMemoryRepo = mockk(relaxed = true),
            teamCityClient = teamCity,
            buildStateTracker = tracker,
        )
        runService = PipelineRunService(runRepo, buildRepo, taskRepo)
        service = BuildControlService(buildRepo, runRepo, collectionRepo, taskRepo, teamCity, orchestrator, tracker)
        runBlocking {
            tester = testCaller(userRepo)
            scope = SharedPoolVisibilityPolicy(userRepo, SHARED_OWNER_EMAIL).scopeFor(tester)
            configRepo.createPresetFromRequest(testSavePresetRequest(name = "preset"), tester.id, tester.email)
            configRepo.createPresetFromRequest(
                testSavePresetRequest(name = CACHE_PRESET).copy(executionValidation = testCacheHousekeepingConfig()),
                tester.id,
                tester.email,
            )
        }
    }

    @Test
    fun `a started build becomes RUNNING`() = runTest {
        startValidation()

        service.handleWebhook(event("BUILD_STARTED", BUILD_1), OwnerScope.All)

        assertEquals(BuildState.RUNNING, buildRepo.findById(BUILD_1, OwnerScope.All)!!.status)
    }

    @Test
    fun `a build canceled in TeamCity returns its running tasks to PENDING`() = runTest {
        val run = startValidation()
        claimTask(run, buildIndex = 0)

        service.handleWebhook(event("BUILD_INTERRUPTED", BUILD_1), OwnerScope.All)

        assertEquals(BuildState.CANCELED, buildRepo.findById(BUILD_1, OwnerScope.All)!!.status)
        assertEquals(0, taskCount(run, TaskStatus.RUNNING))
    }

    @Test
    fun `a failed build returns its running tasks to PENDING and keeps the reason`() = runTest {
        val run = startValidation()
        claimTask(run, buildIndex = 0)

        service.handleWebhook(event("BUILD_FINISHED", BUILD_1, TeamCityBuild(status = "FAILURE", statusText = "Exit code 1")), OwnerScope.All)

        val build = buildRepo.findById(BUILD_1, OwnerScope.All)!!
        assertEquals(BuildState.FAILED, build.status)
        assertEquals("Exit code 1", build.errorMessage)
        assertEquals(0, taskCount(run, TaskStatus.RUNNING))
    }

    @Test
    fun `a late start event does not revive an ended build`() = runTest {
        startValidation()
        service.handleWebhook(event("BUILD_INTERRUPTED", BUILD_1), OwnerScope.All)

        service.handleWebhook(event("BUILD_STARTED", BUILD_1), OwnerScope.All)

        assertEquals(BuildState.CANCELED, buildRepo.findById(BUILD_1, OwnerScope.All)!!.status)
    }

    @Test
    fun `events for builds this environment did not trigger are reported as unknown`() = runTest {
        val outcome = service.handleWebhook(event("BUILD_STARTED", "999"), OwnerScope.All)

        assertEquals(BuildControlService.WebhookOutcome.UNKNOWN_BUILD, outcome)
    }

    @Test
    fun `stopping a build cancels it in TeamCity and frees its tasks`() = runTest {
        val run = startValidation()
        claimTask(run, buildIndex = 0)

        val result = service.stopBuild(BUILD_1, scope, tester.email)

        assertIs<ServiceResult.Success<Unit>>(result)
        assertEquals(listOf(BUILD_1), teamCity.canceled)
        assertEquals(BuildState.CANCELED, buildRepo.findById(BUILD_1, OwnerScope.All)!!.status)
        assertEquals(0, taskCount(run, TaskStatus.RUNNING))
    }

    @Test
    fun `a build that ended on its own while being stopped is recorded as it ended`() = runTest {
        startValidation()
        teamCity.failCancel = true
        teamCity.builds[BUILD_1] = TeamCityBuild(state = "finished", status = "SUCCESS")

        val result = service.stopBuild(BUILD_1, scope, tester.email)

        assertIs<ServiceResult.Success<Unit>>(result)
        assertEquals(BuildState.FINISHED, buildRepo.findById(BUILD_1, OwnerScope.All)!!.status)
    }

    @Test
    fun `a build outside the caller's scope cannot be stopped`() = runTest {
        startValidation()

        val result = service.stopBuild(BUILD_1, OwnerScope.Owners(listOf("someone-else")), "user@example.com")

        assertIs<ServiceResult.Error>(result)
        assertEquals(emptyList(), teamCity.canceled)
    }

    @Test
    fun `a webhook for a build outside the caller's scope changes nothing`() = runTest {
        val run = startValidation()
        claimTask(run, buildIndex = 0)

        val outcome = service.handleWebhook(event("BUILD_INTERRUPTED", BUILD_1), OwnerScope.Owners(listOf("someone-else")))

        assertEquals(BuildControlService.WebhookOutcome.UNKNOWN_BUILD, outcome)
        assertEquals(BuildState.QUEUED, buildRepo.findById(BUILD_1, OwnerScope.All)!!.status)
        assertEquals(1, taskCount(run, TaskStatus.RUNNING))
    }

    @Test
    fun `a run outside the caller's scope has nothing to resume`() = runTest {
        val run = startValidation()
        service.stopRun(run.pipelineRunId, scope, tester.email)

        assertEquals(emptyList(), buildRepo.findResumable(listOf(run.pipelineRunId), OwnerScope.Owners(listOf("someone-else"))))
    }

    @Test
    fun `stopping a run reports a STOPPED run`() = runTest {
        val run = startValidation()

        val result = service.stopRun(run.pipelineRunId, scope, tester.email)

        assertEquals(ServiceResult.Success(2), result)
        assertEquals(RunStatus.STOPPED, runService.getRun(run.pipelineRunId, scope)!!.status)
    }

    @Test
    fun `restarting a stopped build validates the rest of its batch`() = runTest {
        val run = startValidation()
        service.stopBuild(BUILD_1, scope, tester.email)

        val result = service.restartBuild(BUILD_1, scope, TEST_ENV_PARAMETERS)

        assertEquals(BUILD_3, assertIs<ServiceResult.Success<Build>>(result).value.id)
        assertEquals(run.batchIds[0], teamCity.parameter(BUILD_3, "batch_id"))
        assertEquals(RunStatus.QUEUED, runService.getRun(run.pipelineRunId, scope)!!.status)
    }

    @Test
    fun `restarting a validation build needs no GitHub token`() = runTest {
        startValidation()
        service.stopBuild(BUILD_1, scope, tester.email)

        val result = service.restartBuild(BUILD_1, scope, TEST_ENV_PARAMETERS.copy(githubToken = SecretToken("")))

        assertIs<ServiceResult.Success<Build>>(result)
    }

    @Test
    fun `restarting a search build is refused without a GitHub token`() = runTest {
        val started = orchestrator.startSearch(
            tester, scope, CollectionTarget.CreateNew(COLLECTION_TAG),
            PipelineRunParameters(presetName = "preset", searchParameters = SearchParameters(maxTasksToFind = 1), validationParameters = null),
            envParameters = TEST_ENV_PARAMETERS,
        )
        assertIs<ServiceResult.Success<StartedRun>>(started)
        service.stopBuild(BUILD_1, scope, tester.email)

        val result = service.restartBuild(BUILD_1, scope, TEST_ENV_PARAMETERS.copy(githubToken = SecretToken("")))

        assertContains(assertIs<ServiceResult.Error>(result).message, "githubToken")
        assertEquals(1, teamCity.triggered.size)
    }

    @Test
    fun `restarting a validation build keeps the standard agent defaults`() = runTest {
        startValidation()
        service.stopBuild(BUILD_1, scope, tester.email)

        service.restartBuild(BUILD_1, scope, TEST_ENV_PARAMETERS)

        assertNull(teamCity.parameter(BUILD_1, "agent_profile"))
        assertNull(teamCity.parameter(BUILD_3, "agent_profile"))
    }

    @Test
    fun `a successful build cannot be restarted`() = runTest {
        startValidation()
        service.handleWebhook(event("BUILD_FINISHED", BUILD_1, TeamCityBuild(status = "SUCCESS")), OwnerScope.All)

        val result = service.restartBuild(BUILD_1, scope, TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Error>(result)
        assertEquals(2, teamCity.triggered.size)
    }

    @Test
    fun `a successful build releases the tasks it left PENDING to the next run`() = runTest {
        val run = startValidation()
        claimTask(run, buildIndex = 0)

        service.handleWebhook(event("BUILD_FINISHED", BUILD_1, TeamCityBuild(status = "SUCCESS")), OwnerScope.All)

        assertEquals(0, taskRepo.countByBatchId(run.batchIds[0], scope, null))
        assertEquals(2, taskRepo.findPendingIds(run.collectionId, Int.MAX_VALUE).size)
    }

    @Test
    fun `a failed build keeps its PENDING tasks in its batch for a resume`() = runTest {
        val run = startValidation()

        service.handleWebhook(event("BUILD_FINISHED", BUILD_1, TeamCityBuild(status = "FAILURE")), OwnerScope.All)

        assertEquals(2, taskRepo.countByBatchId(run.batchIds[0], scope, TaskStatus.PENDING))
    }

    @Test
    fun `a build the worker reported finished with an error keeps its PENDING tasks in its batch`() = runTest {
        val run = startValidation()

        orchestrator.updateBuildState(BUILD_1, BuildState.FINISHED, "Agent crashed", OwnerScope.All)

        assertEquals(2, taskRepo.countByBatchId(run.batchIds[0], scope, TaskStatus.PENDING))
    }

    @Test
    fun `a new run takes the PENDING tasks a stopped build left in its batch`() = runTest {
        val run = startValidation()
        service.stopBuild(BUILD_1, scope, tester.email)

        val next = assertIs<ServiceResult.Success<StartedRun>>(startValidationOf(run.collectionId)).value

        assertEquals(2, next.batchIds.sumOf { taskRepo.countByBatchId(it, scope, TaskStatus.PENDING) })
        assertEquals(0, taskRepo.countByBatchId(run.batchIds[0], scope, null))
        assertEquals(2, taskRepo.countByBatchId(run.batchIds[1], scope, null))
    }

    @Test
    fun `a new run takes the PENDING tasks a failed build left in its batch`() = runTest {
        val run = startValidation()
        service.handleWebhook(event("BUILD_FINISHED", BUILD_1, TeamCityBuild(status = "FAILURE")), OwnerScope.All)

        val next = assertIs<ServiceResult.Success<StartedRun>>(startValidationOf(run.collectionId)).value

        assertEquals(2, next.batchIds.sumOf { taskRepo.countByBatchId(it, scope, TaskStatus.PENDING) })
    }

    @Test
    fun `a new run leaves the tasks of a stopped batch that was restarted`() = runTest {
        val run = startValidation()
        service.stopBuild(BUILD_1, scope, tester.email)
        service.restartBuild(BUILD_1, scope, TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Error>(startValidationOf(run.collectionId))
        assertEquals(2, taskRepo.countByBatchId(run.batchIds[0], scope, TaskStatus.PENDING))
    }

    @Test
    fun `a new run that takes a stopped batch's tasks while its restart is triggered keeps them once the restart is done`() = runTest {
        val run = startValidation()
        service.stopBuild(BUILD_1, scope, tester.email)
        lateinit var next: StartedRun
        teamCity.beforeNextTrigger { next = assertIs<ServiceResult.Success<StartedRun>>(startValidationOf(run.collectionId)).value }

        val restart = assertIs<ServiceResult.Success<Build>>(service.restartBuild(BUILD_1, scope, TEST_ENV_PARAMETERS)).value
        service.handleWebhook(event("BUILD_FINISHED", restart.id, TeamCityBuild(status = "SUCCESS")), OwnerScope.All)

        assertEquals(2, next.batchIds.sumOf { taskRepo.countByBatchId(it, scope, TaskStatus.PENDING) })
    }

    @Test
    fun `a stopped run has nothing to resume once a new run took its tasks`() = runTest {
        val run = startValidation()
        service.stopRun(run.pipelineRunId, scope, tester.email)
        startValidationOf(run.collectionId)

        val result = service.resumeRun(run.pipelineRunId, tester, scope, TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Error>(result)
    }

    // A creation time in the future stands for a clock that has not moved on: in SQLite, a restart within the
    // millisecond of its build gets the same timestamp.
    @Test
    fun `a restart is the newest attempt of its batch even when the clock has not moved on since its build`() = runTest {
        val run = startValidation()
        stampCreatedAt(BUILD_1, Clock.System.now() + 1.hours)
        service.stopBuild(BUILD_1, scope, tester.email)
        service.restartBuild(BUILD_1, scope, TEST_ENV_PARAMETERS)
        service.pauseCollection(run.collectionId, scope, tester.email)

        val resumable = buildRepo.findResumable(listOf(run.pipelineRunId), OwnerScope.All)

        assertEquals(setOf(BUILD_2, BUILD_3), resumable.map { it.id }.toSet())
        assertIs<ServiceResult.Error>(service.restartBuild(BUILD_1, scope, TEST_ENV_PARAMETERS))
    }

    @Test
    fun `a build that was already restarted cannot be restarted again`() = runTest {
        startValidation()
        service.stopBuild(BUILD_1, scope, tester.email)
        service.restartBuild(BUILD_1, scope, TEST_ENV_PARAMETERS)

        val result = service.restartBuild(BUILD_1, scope, TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Error>(result)
    }

    @Test
    fun `resuming a paused dataset restarts only batches with tasks left`() = runTest {
        val run = startValidation()
        service.pauseCollection(run.collectionId, scope, tester.email)
        finishBatch(run.batchIds[1])

        val result = service.resumeCollection(run.collectionId, tester, scope, TEST_ENV_PARAMETERS)

        assertEquals(listOf(BUILD_3), assertIs<ServiceResult.Success<List<Build>>>(result).value.map { it.id })
        assertEquals(run.batchIds[0], teamCity.parameter(BUILD_3, "batch_id"))
    }

    @Test
    fun `only the newest attempt of a batch is resumable`() = runTest {
        val run = startValidation()
        service.stopBuild(BUILD_1, scope, tester.email)
        service.restartBuild(BUILD_1, scope, TEST_ENV_PARAMETERS)
        service.pauseCollection(run.collectionId, scope, tester.email)

        val resumable = buildRepo.findResumable(listOf(run.pipelineRunId), OwnerScope.All)

        assertEquals(setOf(BUILD_2, BUILD_3), resumable.map { it.id }.toSet())
    }

    @Test
    fun `TeamCity's report of a stop frees a task an old worker without a build id claimed after the stop`() = runTest {
        val run = startValidation()
        service.stopBuild(BUILD_1, scope, tester.email)
        claimTask(run, buildIndex = 0)

        service.handleWebhook(event("BUILD_INTERRUPTED", BUILD_1), OwnerScope.All)

        assertEquals(0, taskCount(run, TaskStatus.RUNNING))
    }

    @Test
    fun `a run whose builds predate status tracking reports UNKNOWN and cannot be restarted`() = runTest {
        val run = startValidation()
        buildRepo.transitionStatus(BUILD_1, BuildState.UNKNOWN, null, OwnerScope.All)
        buildRepo.transitionStatus(BUILD_2, BuildState.UNKNOWN, null, OwnerScope.All)

        assertEquals(RunStatus.UNKNOWN, runService.getRun(run.pipelineRunId, scope)!!.status)
        assertIs<ServiceResult.Error>(service.restartBuild(BUILD_1, scope, TEST_ENV_PARAMETERS))
    }

    @Test
    fun `a build marked UNKNOWN by the migration still follows its webhooks`() = runTest {
        val run = startValidation()
        claimTask(run, buildIndex = 0)
        buildRepo.transitionStatus(BUILD_1, BuildState.UNKNOWN, "Not tracked", OwnerScope.All)

        service.handleWebhook(event("BUILD_STARTED", BUILD_1), OwnerScope.All)
        service.handleWebhook(event("BUILD_FINISHED", BUILD_1, TeamCityBuild(status = "FAILURE")), OwnerScope.All)

        assertEquals(BuildState.FAILED, buildRepo.findById(BUILD_1, OwnerScope.All)!!.status)
        assertEquals(0, taskCount(run, TaskStatus.RUNNING))
    }

    @Test
    fun `a build BenchRoom recorded as stopped cannot claim another task`() = runTest {
        val run = startValidation()
        service.stopBuild(BUILD_1, scope, tester.email)

        val claimed = taskRepo.claimNextTaskInstance(run.batchIds[0], ValidationStage.EXECUTION_VALIDATION, buildId = BUILD_1, scope = scope)

        assertNull(claimed)
        assertEquals(0, taskCount(run, TaskStatus.RUNNING))
    }

    @Test
    fun `a live build claims a task as its own, so its stop frees it`() = runTest {
        val run = startValidation()

        val claimed = taskRepo.claimNextTaskInstance(run.batchIds[0], ValidationStage.EXECUTION_VALIDATION, buildId = BUILD_1, scope = scope)
        service.stopBuild(BUILD_1, scope, tester.email)

        assertNotNull(claimed)
        assertEquals(0, taskCount(run, TaskStatus.RUNNING))
    }

    @Test
    fun `a build BenchRoom does not know cannot claim`() = runTest {
        val run = startValidation()

        assertNull(taskRepo.claimNextTaskInstance(run.batchIds[0], ValidationStage.EXECUTION_VALIDATION, buildId = "999", scope = scope))
    }

    @Test
    fun `a task at Dockerfile validation keeps its results when TeamCity cancels its build, and is claimed there again`() = runTest {
        val run = startValidation()
        val task = assertNotNull(taskRepo.claimNextTaskInstance(run.batchIds[0], ValidationStage.EXECUTION_VALIDATION, buildId = BUILD_1, scope = scope))
        taskRepo.saveStageResults(run.collectionId, run.batchIds[0], task.copy(executionValidationReport = REPORT), scope)
        assertEquals(task.instanceId, taskRepo.claimNextTaskInstance(run.batchIds[0], ValidationStage.DOCKERFILE_VALIDATION, buildId = BUILD_1, scope = scope)?.instanceId)

        service.handleWebhook(event("BUILD_INTERRUPTED", BUILD_1), OwnerScope.All)

        val returned = assertNotNull(taskRepo.findByTaskInstanceId(task.instanceId, scope))
        assertEquals(TaskStatus.PENDING, returned.status)
        assertEquals(REPORT, returned.executionValidationReport)
        assertEquals(task.instanceId, taskRepo.claimNextTaskInstance(run.batchIds[0], ValidationStage.DOCKERFILE_VALIDATION, scope = scope)?.instanceId)
    }

    @Test
    fun `a stopped build cannot claim a task waiting for a later stage either`() = runTest {
        val run = startValidation()
        val claimed = assertNotNull(taskRepo.claimNextTaskInstance(run.batchIds[0], ValidationStage.EXECUTION_VALIDATION, buildId = BUILD_1, scope = scope))
        taskRepo.saveStageResults(run.collectionId, run.batchIds[0], claimed.copy(executionValidationReport = REPORT), scope)

        service.stopBuild(BUILD_1, scope, tester.email)

        assertNull(taskRepo.claimNextTaskInstance(run.batchIds[0], ValidationStage.DOCKERFILE_VALIDATION, buildId = BUILD_1, scope = scope))
        assertEquals(TaskStatus.PENDING, taskRepo.findByTaskInstanceId(claimed.instanceId, scope)?.status)
    }

    private fun stampCreatedAt(buildId: String, createdAt: Instant) = transaction {
        BuildsTable.update({ BuildsTable.id eq buildId }) { it[BuildsTable.createdAt] = createdAt }
    }

    private suspend fun startValidation(presetName: String = "preset"): StartedRun {
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        taskRepo.saveAll(collection.id, (1..4).map { task(it) })
        return assertIs<ServiceResult.Success<StartedRun>>(startValidationOf(collection.id, presetName)).value
    }

    private suspend fun startValidationOf(collectionId: String, presetName: String = "preset"): ServiceResult<StartedRun> {
        val params = PipelineRunParameters(
            presetName = presetName,
            searchParameters = null,
            validationParameters = ValidationParameters(
                maxTasksToValidate = null,
                maxParallelTeamCityBuilds = 2,
            ),
            specificCommitHashes = emptyList(),
            specificPrNumbers = emptyList(),
            specificRepoIdentifiers = emptyList(),
        )
        return orchestrator.startValidation(tester, scope, params = params, collectionId = collectionId, envParameters = TEST_ENV_PARAMETERS)
    }

    private suspend fun claimTask(run: StartedRun, buildIndex: Int) {
        taskRepo.claimNextTaskInstance(run.batchIds[buildIndex], ValidationStage.EXECUTION_VALIDATION, scope = scope)!!
    }

    private suspend fun finishBatch(batchId: String) {
        val collectionId = collectionRepo.findByTag(COLLECTION_TAG, scope).single().id
        taskRepo.findByBatchId(batchId, scope, null, Page.of(null, null)).forEach {
            arrangeTaskStatus(collectionId, it.instanceId, TaskStatus.SUCCESS)
        }
    }

    private suspend fun taskCount(run: StartedRun, status: TaskStatus): Long =
        run.batchIds.sumOf { taskRepo.countByBatchId(it, scope, status) }

    private fun event(type: String, buildId: String, build: TeamCityBuild = TeamCityBuild()) =
        TeamCityWebhookEvent(type, build.copy(id = buildId.toLong()))

    private fun task(i: Int) = TaskInstance(
        instanceId = "task-$i",
        changeId = i.toString(),
        repo = "owner/repo",
        baseCommit = "abc",
        patch = "diff",
        problemStatement = "problem",
        createdAt = Instant.parse("2024-01-01T00:00:00Z"),
        isCommit = false,
        status = TaskStatus.PENDING,
        version = null,
    )
}
