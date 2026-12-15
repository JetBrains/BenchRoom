package org.jetbrains.research.benchmark.assistant.orchestrator.service

import org.jetbrains.research.benchmark.assistant.common.model.domain.Collection
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage

import io.mockk.coEvery
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.Page
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.CollectionTarget
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.Preset
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.orchestrator.TEST_ENV_PARAMETERS
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.common.model.domain.PipelineRunParameters
import org.jetbrains.research.benchmark.assistant.common.model.domain.SearchParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.StartedRun
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.*
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.TeamCityClient
import org.jetbrains.research.benchmark.assistant.orchestrator.testAdminCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.testCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.createPresetFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.updatePresetFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.testSearchPresetSections
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OwnershipTest {

    private lateinit var userRepo: UserRepository
    private lateinit var policy: VisibilityPolicy
    private lateinit var configRepo: ConfigRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var runRepo: PipelineRunRepository
    private lateinit var taskRepo: TaskInstanceRepository
    private lateinit var teamCityClient: TeamCityClient
    private lateinit var service: OrchestratorService
    private lateinit var runService: PipelineRunService

    private lateinit var alice: CallerIdentity.User
    private lateinit var bob: CallerIdentity.User
    private lateinit var admin: CallerIdentity.User
    private lateinit var shared: CallerIdentity.User
    private val teamcity = CallerIdentity.Service("teamcity")

    companion object {
        @JvmStatic
        @BeforeAll
        fun setUpDatabase() {
            Database.connect(SingleConnectionDataSource())
        }
    }

    @BeforeEach
    fun setUp() {
        resetDatabase()
        val ioDispatcher = Dispatchers.IO
        userRepo = UserRepository(ioDispatcher)
        policy = SharedPoolVisibilityPolicy(userRepo, SHARED_OWNER_EMAIL)
        configRepo = ConfigRepository(ioDispatcher)
        collectionRepo = CollectionRepository(ioDispatcher)
        runRepo = PipelineRunRepository(ioDispatcher)
        taskRepo = TaskInstanceRepository(ioDispatcher)
        teamCityClient = mockk(relaxed = true)
        coEvery { teamCityClient.triggerSearchBuild(any(), any()) } returns "tc-build-1"
        runBlocking {
            alice = testCaller(userRepo, "alice@example.com")
            bob = testCaller(userRepo, "bob@example.com")
            admin = testAdminCaller(userRepo)
            shared = testCaller(userRepo, SHARED_OWNER_EMAIL)
        }
        service = OrchestratorService(
            runRepo = runRepo,
            batchRepo = mockk(relaxed = true),
            buildRepo = mockk(relaxed = true),
            collectionRepo = collectionRepo,
            configRepo = configRepo,
            taskInstanceRepo = taskRepo,
            executionValidationMemoryRepo = mockk(relaxed = true),
            teamCityClient = teamCityClient,
            )
        runService = PipelineRunService(
            runRepo = runRepo,
            buildRepo = mockk(relaxed = true),
            taskRepo = taskRepo,
            )
    }

    @Test
    fun `a user does not see another user's presets`() = runTest {
        service.createPresetFromRequest(alice, testSavePresetRequest(name = "alices-config"))

        val bobsView = assertIs<ServiceResult.Success<List<Preset>>>(service.listPresets(policy.scopeFor(bob))).value
        assertTrue(bobsView.none { it.name == "alices-config" })
        assertIs<ServiceResult.Error>(service.getPresetByName("alices-config", policy.scopeFor(bob)))
    }

    @Test
    fun `everyone sees and can modify the shared user's presets`() = runTest {
        val sharedPreset = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(shared, testSavePresetRequest(name = "shared-config"))
        ).value

        val bobsView = assertIs<ServiceResult.Success<List<Preset>>>(service.listPresets(policy.scopeFor(bob))).value
        assertTrue(bobsView.any { it.name == "shared-config" })

        val updated = assertIs<ServiceResult.Success<Preset>>(
            service.updatePresetFromRequest(sharedPreset.id, testSavePresetRequest(name = "shared-config", description = "edited by bob"), policy.scopeFor(bob))
        ).value
        assertEquals("edited by bob", updated.description)
        assertEquals(SHARED_OWNER_EMAIL, updated.ownerEmail, "editing must not change ownership")

        assertIs<ServiceResult.Success<Unit>>(service.deletePreset(sharedPreset.id, policy.scopeFor(alice)))
    }

    @Test
    fun `admins see every user's presets`() = runTest {
        service.createPresetFromRequest(alice, testSavePresetRequest(name = "alices-config"))
        service.createPresetFromRequest(bob, testSavePresetRequest(name = "bobs-config"))

        val adminView = assertIs<ServiceResult.Success<List<Preset>>>(service.listPresets(policy.scopeFor(admin))).value
        assertEquals(setOf("alices-config", "bobs-config"), adminView.map { it.name }.toSet())
    }

    @Test
    fun `preset names are unique per owner, not globally`() = runTest {
        assertIs<ServiceResult.Success<Preset>>(service.createPresetFromRequest(alice, testSavePresetRequest(name = "same-name")))
        assertIs<ServiceResult.Success<Preset>>(service.createPresetFromRequest(bob, testSavePresetRequest(name = "same-name")))
        assertIs<ServiceResult.Error>(service.createPresetFromRequest(alice, testSavePresetRequest(name = "same-name")))
    }

    @Test
    fun `presets carry their owner's email`() = runTest {
        service.createPresetFromRequest(alice, testSavePresetRequest(name = "alices-config"))
        val listed = assertIs<ServiceResult.Success<List<Preset>>>(service.listPresets(policy.scopeFor(alice))).value
        assertEquals("alice@example.com", listed.single { it.name == "alices-config" }.ownerEmail)
    }

    @Test
    fun `runs are visible to their owner and admins but not to other users`() = runTest {
        val runId = startSearchAs(alice, tag = "alices-tag")

        assertNotNull(runService.getRun(runId, policy.scopeFor(alice)))
        assertNotNull(runService.getRun(runId, policy.scopeFor(admin)))
        assertNull(runService.getRun(runId, policy.scopeFor(bob)))
        assertTrue(runService.listRecentRuns(policy.scopeFor(bob)).none { it.id == runId })
        assertTrue(runService.listRecentRuns(policy.scopeFor(admin)).any { it.id == runId })
    }

    @Test
    fun `the shared user's runs are visible to admins but not to other users`() = runTest {
        val runId = startSearchAs(shared, tag = "shared-tag")

        assertNotNull(runService.getRun(runId, policy.scopeFor(shared)))
        assertNotNull(runService.getRun(runId, policy.scopeFor(admin)))
        assertTrue(runService.listRecentRuns(policy.scopeFor(admin)).any { it.id == runId })
        assertNull(runService.getRun(runId, policy.scopeFor(bob)))
        assertTrue(runService.listRecentRuns(policy.scopeFor(bob)).none { it.id == runId })
        assertIs<ServiceResult.Error>(service.getConfigByPipelineRunId(runId, policy.scopeFor(bob)))
    }

    @Test
    fun `the shared user's datasets stay visible and usable to everyone`() = runTest {
        val sharedRun = startSearchAs(shared, tag = "shared-tag")
        val collectionId = assertNotNull(runService.getRun(sharedRun, policy.scopeFor(shared))).collection.id
        taskRepo.saveAll(collectionId, listOf(pendingTask()))

        val bobsCollections = assertIs<ServiceResult.Success<List<Collection>>>(service.listCollections(policy.scopeFor(bob))).value
        assertTrue(bobsCollections.any { it.id == collectionId })
        assertEquals(1, runService.getTaskInstancesByCollectionId(collectionId, policy.scopeFor(bob), page = Page.UNBOUNDED).size)

        val bobsRun = service.startSearch(
            bob, policy.scopeFor(bob), CollectionTarget.UseExisting(collectionId), searchParams(),
            TEST_ENV_PARAMETERS, testSearchPresetSections(),
        )
        val bobsRunId = assertIs<ServiceResult.Success<StartedRun>>(bobsRun).value.pipelineRunId
        assertEquals(listOf(bobsRunId), runService.listRecentRuns(policy.scopeFor(bob)).map { it.id })
    }

    @Test
    fun `a run's config is readable by its owner and the service account but not other users`() = runTest {
        val runId = startSearchAs(alice, tag = "alices-tag")

        assertIs<ServiceResult.Success<*>>(service.getConfigByPipelineRunId(runId, policy.scopeFor(alice)))
        // TeamCity workers act on runs users started, so the service identity reads any run.
        assertIs<ServiceResult.Success<*>>(service.getConfigByPipelineRunId(runId, policy.scopeFor(teamcity)))
        assertIs<ServiceResult.Error>(service.getConfigByPipelineRunId(runId, policy.scopeFor(bob)))
    }

    @Test
    fun `collection tags are unique per owner, not globally`() = runTest {
        val alicesRun = startSearchAs(alice, tag = "contested-tag")

        // Bob using the same tag gets his OWN collection — another user's tag never blocks.
        val bobsRun = startSearchAs(bob, tag = "contested-tag")

        val alicesCollection = assertNotNull(runService.getRun(alicesRun, policy.scopeFor(alice))).collection
        val bobsCollection = assertNotNull(runService.getRun(bobsRun, policy.scopeFor(bob))).collection
        assertEquals("contested-tag", alicesCollection.tag)
        assertEquals("contested-tag", bobsCollection.tag)
        assertTrue(alicesCollection.id != bobsCollection.id)

        // ...while alice naming it again is a conflict, even though bob holds the same name: a name
        // she already owns has to be picked by id.
        val alicesSecondRun = service.startSearch(
            alice, policy.scopeFor(alice), CollectionTarget.CreateNew("contested-tag"), searchParams(),
            TEST_ENV_PARAMETERS, testSearchPresetSections(),
        )
        assertEquals(ErrorKind.Conflict, assertIs<ServiceResult.Error>(alicesSecondRun).kind)
    }

    @Test
    fun `task instances are scoped through their collection's owner`() = runTest {
        val runId = startSearchAs(alice, tag = "alices-tag")
        val collectionId = assertNotNull(runService.getRun(runId, policy.scopeFor(alice))).collection.id
        taskRepo.saveAll(collectionId, listOf(pendingTask()))
        taskRepo.assignBatchesAndBuilds(listOf(taskRepo.findPendingIds(collectionId, Int.MAX_VALUE) to "alices-batch"), buildAssignments = emptyList())

        // Even knowing the collection id, bob sees nothing and cannot claim; alice, admins and
        // the TC service see the task.
        assertEquals(emptyList(), runService.getTaskInstancesByCollectionId(collectionId, policy.scopeFor(bob), page = Page.UNBOUNDED))
        assertNull(service.claimNextTaskInstance("alices-batch", ValidationStage.EXECUTION_VALIDATION, scope = policy.scopeFor(bob)))
        assertEquals(1, runService.getTaskInstancesByCollectionId(collectionId, policy.scopeFor(alice), page = Page.UNBOUNDED).size)
        assertEquals(1, runService.getTaskInstancesByCollectionId(collectionId, policy.scopeFor(admin), page = Page.UNBOUNDED).size)
        assertNotNull(service.claimNextTaskInstance("alices-batch", ValidationStage.EXECUTION_VALIDATION, scope = policy.scopeFor(teamcity)))
    }

    private fun pendingTask() = org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance(
        instanceId = "owner-test-task-1",
        changeId = "1",
        repo = "owner/repo",
        baseCommit = "base-sha",
        patch = "patch",
        testPatch = "test patch",
        problemStatement = "problem",
        hintsText = null,
        tags = emptyList(),
        createdAt = kotlin.time.Instant.parse("2026-01-01T00:00:00Z"),
        issueNumbers = emptyList(),
        failToPass = emptyList(),
        passToPass = emptyList(),
        dockerFileContent = null,
        imageUrl = null,
        postCloneScript = null,
        postCloneScriptName = null,
        url = null,
        httpUrl = null,
        sshUrl = null,
        isCommit = false,
        status = org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus.PENDING,
        version = null,
    )

    @Test
    fun `runs carry their owner's email`() = runTest {
        val runId = startSearchAs(alice, tag = "alices-tag")
        assertEquals(alice.email, assertNotNull(runService.getRun(runId, policy.scopeFor(alice))).ownerEmail)
    }

    private suspend fun startSearchAs(caller: CallerIdentity.User, tag: String): String {
        val result = service.startSearch(caller, policy.scopeFor(caller), CollectionTarget.CreateNew(tag), searchParams(), TEST_ENV_PARAMETERS, testSearchPresetSections())
        return assertIs<ServiceResult.Success<StartedRun>>(result).value.pipelineRunId
    }

    private fun searchParams() = PipelineRunParameters(
        presetName = "inline-config",
        searchParameters = SearchParameters(maxTasksToFind = 1),
        validationParameters = null,
    )
}
