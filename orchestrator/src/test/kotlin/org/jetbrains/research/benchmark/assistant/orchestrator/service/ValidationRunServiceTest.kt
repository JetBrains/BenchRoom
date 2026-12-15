package org.jetbrains.research.benchmark.assistant.orchestrator.service

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ImageSavingMethod
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.testCollection
import org.jetbrains.research.benchmark.assistant.orchestrator.createPresetFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.testCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.*
import io.mockk.coEvery
import io.mockk.every
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.research.benchmark.assistant.common.model.domain.*
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.AgentProfile
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.orchestrator.TEST_ENV_PARAMETERS
import org.jetbrains.research.benchmark.assistant.orchestrator.TEST_BUILD_CONFIG_ID
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunEnvParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.StartedRun
import org.jetbrains.research.benchmark.assistant.orchestrator.model.response.toResponse
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.*
import org.jetbrains.research.benchmark.assistant.orchestrator.repositoryInImageDockerConfig
import org.jetbrains.research.benchmark.assistant.orchestrator.testCacheHousekeepingConfig
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.TeamCityClient
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.testValidationPresetSections
import org.jetbrains.research.benchmark.assistant.orchestrator.shareAcceptance
import org.jetbrains.research.benchmark.assistant.orchestrator.testAcceptedOutcome
import org.jetbrains.research.benchmark.assistant.orchestrator.testExecutionReport
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.Page
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationRunConfig
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ValidationRunServiceTest {

    private lateinit var userRepo: UserRepository
    private lateinit var policy: VisibilityPolicy
    private lateinit var tester: CallerIdentity.User

    private lateinit var configRepo: ConfigRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var runRepo: PipelineRunRepository
    private lateinit var buildRepo: BuildRepository
    private lateinit var batchRepo: ValidationBatchRepository
    private lateinit var taskInstanceRepo: TaskInstanceRepository
    private lateinit var teamCityClient: TeamCityClient
    private lateinit var service: OrchestratorService

    companion object {
        private const val PRESET_NAME = "my-preset"
        private const val COLLECTION_TAG = "my-tag"
        private const val TC_BUILD_ID_1 = "tc-build-1"
        private const val TC_BUILD_ID_2 = "tc-build-2"
        private const val TC_BUILD_ID_3 = "tc-build-3"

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
        tester = runBlocking { testCaller(userRepo) }
        configRepo = ConfigRepository(ioDispatcher)
        collectionRepo = CollectionRepository(ioDispatcher)
        runRepo = PipelineRunRepository(ioDispatcher)
        buildRepo = BuildRepository(ioDispatcher)
        batchRepo = ValidationBatchRepository(ioDispatcher)
        taskInstanceRepo = TaskInstanceRepository(ioDispatcher)
        teamCityClient = mockk()
        every { teamCityClient.buildConfigId } returns TEST_BUILD_CONFIG_ID
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } returnsMany listOf(
            TC_BUILD_ID_1, TC_BUILD_ID_2, TC_BUILD_ID_3
        )
        service = orchestratorService()
    }

    @Test
    fun `start validation creates new run when it does not exist`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)

        val result = service.startValidation(tester, policy.scopeFor(tester), collectionId = collectionId, params = validationParams(), envParameters = TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val runs = transaction { PipelineRunsTable.selectAll().toList() }
        assertEquals(1, runs.size)
    }

    @Test
    fun `smoke validation is rejected when the environment has not enabled it`() = runTest {
        val result = service.startValidation(
            tester,
            policy.scopeFor(tester),
            collectionId = "unused-collection",
            params = validationParams(),
            smokeMode = true,
        )

        assertIs<ServiceResult.Error>(result)
        assertContains(result.message, "not enabled")
    }

    @Test
    fun `enabled smoke validation needs no external credentials`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)
        val smokeService = orchestratorService(smokeModeEnabled = true)

        val result = smokeService.startValidation(
            tester,
            policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(),
            envParameters = null,
            smokeMode = true,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val forwarded = slot<RunEnvParameters>()
        coVerify { teamCityClient.triggerValidationBuild(any(), any(), capture(forwarded), any()) }
        assertTrue(forwarded.captured.smokeMode)
        assertTrue(forwarded.captured.githubToken.isBlank())
        assertTrue(forwarded.captured.litellmToken.isBlank())
    }

    @Test
    fun `start validation checks the LiteLLM token and no search-service tokens`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)
        val checked = mutableListOf<RunToken>()
        val recording = orchestratorService(tokenVerifier = { token, _ ->
            checked += token
            null
        })

        val result = recording.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<*>>(result)
        assertEquals(listOf<RunToken>(RunToken.Llm), checked)
    }

    @Test
    fun `start validation is refused without triggering a build when the LLM token fails its check`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)
        val rejecting = orchestratorService(tokenVerifier = { _, _ -> "HTTP 401" })

        val result = rejecting.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Error>(result)
        assertEquals(ErrorCodes.TOKEN_CHECK_FAILED, result.code)
        coVerify(exactly = 0) { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) }
        assertEquals(0L, transaction { PipelineRunsTable.selectAll().count() })
    }

    @Test
    fun `start validation rejects an unknown collection id`() = runTest {
        setUpPresetAndCollection()

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = "no-such-collection",
            params = validationParams(),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertEquals(ErrorKind.NotFound, assertIs<ServiceResult.Error>(result).kind)
        assertTrue(transaction { PipelineRunsTable.selectAll().empty() })
    }

    // Outside the caller's scope a collection is indistinguishable from one that does not exist.
    @Test
    fun `start validation cannot validate another user's collection`() = runTest {
        setUpPresetAndCollection()
        val other = testCaller(userRepo, email = "other@example.com")
        val othersCollection = collectionRepo.testCollection(COLLECTION_TAG, other)
        insertPendingTasks(othersCollection.id, count = 1)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = othersCollection.id,
            params = validationParams(),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertEquals(ErrorKind.NotFound, assertIs<ServiceResult.Error>(result).kind)
        assertTrue(transaction { PipelineRunsTable.selectAll().empty() })
        assertTrue(transaction { TaskInstancesTable.selectAll().where { TaskInstancesTable.batchId.isNotNull() }.empty() })
    }

    @Test
    fun `start validation rejects no pending tasks`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()

        val result = service.startValidation(tester, policy.scopeFor(tester), collectionId = collectionId, params = validationParams(), envParameters = TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Error>(result)
    }

    @Test
    fun `start validation rejects blank credentials when no default is configured`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)

        val serviceWithoutDefaults = orchestratorService(defaultEnvParameters = RunEnvParameters())
        val result = serviceWithoutDefaults.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(),
            envParameters = RunEnvParameters(),
        )

        assertIs<ServiceResult.Error>(result)
    }

    @Test
    fun `start validation needs no GitHub token`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)

        val serviceWithoutDefaults = orchestratorService(defaultEnvParameters = RunEnvParameters())
        val result = serviceWithoutDefaults.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(),
            envParameters = RunEnvParameters(litellmToken = SecretToken("ll-key"), litellmBaseUrl = "https://litellm.example.invalid"),
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
    }

    // Resolve the requested preset before reporting any missing credentials.
    @Test
    fun `start validation reports an unknown preset before missing credentials`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(presetName = "no-such-config"),
            envParameters = RunEnvParameters(),
        )

        val error = assertIs<ServiceResult.Error>(result)
        assertEquals(ErrorKind.NotFound, error.kind)
        assertContains(error.message, "no-such-config")
    }

    @Test
    fun `start validation respects max tasks to validate even when there are more pending tasks`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 10)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxTasksToValidate = 3, maxParallelTeamCityBuilds = 1),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val assignedTasks = transaction {
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.batchId.isNotNull() }
                .toList()
        }
        assertEquals(3, assignedTasks.size)
    }

    @Test
    fun `start validation uses all pending tasks when max is null`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 5)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxTasksToValidate = null, maxParallelTeamCityBuilds = 1),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val assignedTasks = transaction {
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.batchId.isNotNull() }
                .toList()
        }
        assertEquals(5, assignedTasks.size)
    }

    @Test
    fun `start validation rejects more parallel builds than the queue budget allows`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 20)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(
                maxParallelTeamCityBuilds = BatchLimits.STANDARD.maxParallelBuilds + 1,
            ),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Error>(result)
        assertContains(result.message, "maxParallelTeamCityBuilds")
        assertEquals(0, transaction { ValidationBatchesTable.selectAll().count() })
    }

    @Test
    fun `start validation runs at the full parallel build limit`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        val builds = BatchLimits.STANDARD.maxParallelBuilds
        insertPendingTasks(collectionId, count = builds * 2)
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } returnsMany (1..builds).map { "tc-build-$it" }

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = builds),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        assertEquals(builds, result.value.launchedBuildIds.size)
        assertEquals(builds.toLong(), transaction { ValidationBatchesTable.selectAll().count() })
    }

    // The point of leaving it out: a caller that knows how many tasks it wants validated
    // should not have to work out how they are allowed to be split.
    @Test
    fun `start validation splits the tasks itself when no build count is given`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 40)
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } returnsMany (1..25).map { "tc-build-$it" }

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = null),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        // Several builds near targetBuildMinutes, not one that fills maxTasksPerBatch.
        assertEquals(4, result.value.launchedBuildIds.size)
        assertEquals(listOf(10L, 10L, 10L, 10L), batchSizes())
    }

    @Test
    fun `start validation splits a full run over every build it may use`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        val builds = BatchLimits.STANDARD.maxParallelBuilds
        insertPendingTasks(collectionId, count = BatchLimits.STANDARD.maxTasksPerRun)
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } returnsMany (1..builds).map { "tc-build-$it" }

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = null),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        assertEquals(builds, result.value.launchedBuildIds.size)
        assertTrue(batchSizes().all { it <= BatchLimits.STANDARD.maxTasksPerBatch })
    }

    // A batch this small costs more in build setup than it validates, so the split it picks
    // leaves tasks together rather than taking a slot per task.
    @Test
    fun `start validation does not spread a handful of tasks over a build each`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 4)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = null),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        assertEquals(1, result.value.launchedBuildIds.size)
    }

    @Test
    fun `start validation rejects more tasks than a single run may hold`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(
                maxTasksToValidate = BatchLimits.STANDARD.maxTasksPerRun + 1,
                maxParallelTeamCityBuilds = 1,
            ),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Error>(result)
        assertContains(result.message, "tasks.count")
    }

    // The heap overflow this limit came out of: a batch over maxTasksPerBatch is also a
    // build that cannot finish before TeamCity kills it, so it is refused rather than trimmed.
    @Test
    fun `start validation rejects a build count that would oversize its batches`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = BatchLimits.STANDARD.maxTasksPerBatch + 1)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = 1),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Error>(result)
        assertContains(result.message, "at least 2 parallel TeamCity builds")
        assertEquals(0, transaction { ValidationBatchesTable.selectAll().count() })
    }

    @Test
    fun `start validation keeps every batch within the batch limit`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        val builds = BatchLimits.STANDARD.maxParallelBuilds
        insertPendingTasks(collectionId, count = BatchLimits.STANDARD.maxTasksPerRun)
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } returnsMany (1..builds).map { "tc-build-$it" }

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = builds),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val sizes = batchSizes()
        assertEquals(builds, sizes.size)
        assertTrue(sizes.all { it <= BatchLimits.STANDARD.maxTasksPerBatch })
    }

    // Null is the API's "however many are pending", and a dataset can hold more of them
    // than one run may take on.
    @Test
    fun `start validation takes a run's worth of tasks when no maximum is given`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        val builds = BatchLimits.STANDARD.maxParallelBuilds
        insertPendingTasks(collectionId, count = BatchLimits.STANDARD.maxTasksPerRun + 25)
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } returnsMany (1..builds).map { "tc-build-$it" }

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(
                maxTasksToValidate = null,
                maxParallelTeamCityBuilds = builds,
            ),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val assigned = transaction {
            TaskInstancesTable.selectAll().where { TaskInstancesTable.batchId.isNotNull() }.count()
        }
        assertEquals(BatchLimits.STANDARD.maxTasksPerRun.toLong(), assigned)
    }

    @Test
    fun `start validation creates the specified number of batches each containing roughly equal amount of pending tasks`() =
        runTest {
            val (_, collectionId) = setUpPresetAndCollection()
            insertPendingTasks(collectionId, count = 6)
            coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } returnsMany listOf(
                TC_BUILD_ID_1,
                TC_BUILD_ID_2,
                TC_BUILD_ID_3
            )

            service.startValidation(tester, policy.scopeFor(tester),
                collectionId = collectionId,
                params = validationParams(maxParallelTeamCityBuilds = 3),
                envParameters = TEST_ENV_PARAMETERS,
            )

            val batches = transaction { ValidationBatchesTable.selectAll().toList() }
            assertEquals(3, batches.size)
        }

    @Test
    fun `start validation reduces parallelism when fewer tasks exist`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 2)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = 5),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        assertEquals(2, result.value.launchedBuildIds.size)
        val batches = transaction { ValidationBatchesTable.selectAll().toList() }
        assertEquals(2, batches.size)
    }

    @Test
    fun `start validation splits tasks evenly into batches`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 5)
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } returnsMany listOf(
            TC_BUILD_ID_1,
            TC_BUILD_ID_2,
            TC_BUILD_ID_3
        )

        service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = 3),
            envParameters = TEST_ENV_PARAMETERS,
        )

        val batchIds = transaction {
            ValidationBatchesTable.selectAll().map { it[ValidationBatchesTable.id] }
        }
        val tasksPerBatch = batchIds.map { batchId ->
            transaction {
                TaskInstancesTable.selectAll()
                    .where { TaskInstancesTable.batchId eq batchId }
                    .count()
            }
        }
        assertTrue { tasksPerBatch == listOf(2L, 2L, 1L) }
    }

    @Test
    fun `start validation assigns batch ids to selected tasks`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 3)
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } returnsMany listOf(
            TC_BUILD_ID_1,
            TC_BUILD_ID_2,
            TC_BUILD_ID_3
        )

        service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = 3),
            envParameters = TEST_ENV_PARAMETERS,
        )

        val tasksWithBatchId = transaction {
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.collectionId eq collectionId }
                .filter { it[TaskInstancesTable.batchId] != null }
                .toList()
        }
        assertEquals(3, tasksWithBatchId.size)
    }

    @Test
    fun `start validation creates queued build records`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 2)
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } returnsMany listOf(TC_BUILD_ID_1, TC_BUILD_ID_2)

        service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = 2),
            envParameters = TEST_ENV_PARAMETERS,
        )

        val builds = transaction { BuildsTable.selectAll().toList() }
        assertEquals(2, builds.size)
        assertTrue(builds.all { it[BuildsTable.status] == BuildState.QUEUED.name })
        assertTrue(builds.all { it[BuildsTable.buildConfigId] == TEST_BUILD_CONFIG_ID })
    }

    @Test
    fun `start validation assigns TeamCity build ids to tasks`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 2)
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } returnsMany listOf(TC_BUILD_ID_1, TC_BUILD_ID_2)

        service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = 2),
            envParameters = TEST_ENV_PARAMETERS,
        )

        val tasksWithBuildId = transaction {
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.collectionId eq collectionId }
                .filter { it[TaskInstancesTable.teamCityBuildId] != null }
                .toList()
        }
        assertEquals(2, tasksWithBuildId.size)
        val assignedBuildIds = tasksWithBuildId.map { it[TaskInstancesTable.teamCityBuildId] }.toSet()
        assertEquals(setOf(TC_BUILD_ID_1, TC_BUILD_ID_2), assignedBuildIds)
    }

    @Test
    fun `start validation passes correct TeamCity parameters`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = 1),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        coVerify(exactly = 1) {
            teamCityClient.triggerValidationBuild(
                pipelineRunId = result.value.pipelineRunId,
                validationBatchId = result.value.batchIds.first(),
                envParameters = any(),
                agentProfile = any(),
            )
        }
    }

    @Test
    fun `start validation ignores non-pending tasks`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 2)
        insertNonPendingTasks(collectionId, count = 3)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = 1),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val serviceAssignedTasks = transaction {
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.collectionId eq collectionId }
                .filter { it[TaskInstancesTable.batchId] != null }
                .toList()
        }
        assertEquals(2, serviceAssignedTasks.size)
    }

    // A search build appending instances to the same collection while a validation run is in
    // flight leaves the dataset mixed: the first run's tasks carry a batch id (some already
    // claimed and RUNNING, the rest staged but still PENDING), while the newly found ones carry
    // none. Starting validation again must take only the new ones. Re-staging the first run's
    // unclaimed tasks would move them into the new batch, so the still-running build would see
    // its batch drained and exit as if its work were done.
    @Test
    fun `start validation takes only newly added tasks and leaves an in-flight run's batches intact`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 6)
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } returnsMany (1..20).map { "tc-build-$it" }

        val firstRun = service.startValidation(tester, policy.scopeFor(tester), collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = 2),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(firstRun)
        val firstRunBatchIds = firstRun.value.batchIds
        assertEquals(2, firstRunBatchIds.size)
        // Each of the first run's builds claims one task; the remaining four stay staged.
        assertNotNull(taskInstanceRepo.claimNextTaskInstance(firstRunBatchIds[0], ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All))
        assertNotNull(taskInstanceRepo.claimNextTaskInstance(firstRunBatchIds[1], ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All))

        // The concurrent search build finishes, appending 10 instances with no batch id.
        insertPendingTasks(collectionId, count = 10, instancePrefix = "late", firstPrNumber = 1000)

        val secondRun = service.startValidation(tester, policy.scopeFor(tester), collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = 2),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(secondRun)
        val secondRunBatchIds = secondRun.value.batchIds
        val secondRunTasks = transaction {
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.batchId inList secondRunBatchIds }
                .map { it[TaskInstancesTable.taskInstanceId] }
        }
        assertEquals(10, secondRunTasks.size, "the second run stages exactly what the search build added")
        assertTrue(
            secondRunTasks.all { it.startsWith("late-") },
            "no task staged by the first run may be re-assigned to the second run's batches",
        )

        val firstRunStatuses = transaction {
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.batchId inList firstRunBatchIds }
                .map { it[TaskInstancesTable.status] }
        }
        assertEquals(6, firstRunStatuses.size, "the first run's batches keep every task they were given")
        assertEquals(2, firstRunStatuses.count { it == TaskStatus.RUNNING.name })
        assertEquals(4, firstRunStatuses.count { it == TaskStatus.PENDING.name })
        assertNotNull(
            taskInstanceRepo.claimNextTaskInstance(firstRunBatchIds[0], ValidationStage.EXECUTION_VALIDATION, scope = OwnerScope.All),
            "the first run's build can still drain its own batch",
        )
    }

    @Test
    fun `start validation does not select tasks from other collections`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        configRepo.createPresetFromRequest(testSavePresetRequest(name = "other-config"), ownerId = tester.id, ownerEmail = tester.email)
        val otherCollection = collectionRepo.testCollection("other-tag", tester)
        insertPendingTasks(otherCollection.id, count = 5)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Error>(result)
        val assignedTasks = transaction {
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.batchId.isNotNull() }
                .toList()
        }
        assertTrue(assignedTasks.isEmpty())
    }

    @Test
    fun `start validation stores the sections sent with the request as the run's own config`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(),
            envParameters = TEST_ENV_PARAMETERS,
            presetSections = testValidationPresetSections(),
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val stored = transaction {
            ConfigsTable.selectAll().where { ConfigsTable.id eq runConfigId(result.value.pipelineRunId) }.single()
        }
        assertFalse(stored[ConfigsTable.isPreset])
        assertEquals(PRESET_NAME, stored[ConfigsTable.name])
    }

    @Test
    fun `start validation yields a validation-typed config with no search sections`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)
        val scope = policy.scopeFor(tester)
        val result = service.startValidation(tester, scope,
            collectionId = collectionId,
            params = validationParams(),
            envParameters = TEST_ENV_PARAMETERS,
            presetSections = testValidationPresetSections(),
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        // The request carried no search settings, so none are stored against the run...
        val storedRunConfigId = runConfigId(result.value.pipelineRunId)
        assertEquals(0, transaction {
            TaskGenerationConfigsTable.selectAll()
                .where { TaskGenerationConfigsTable.configId eq storedRunConfigId }
                .count()
        })
        // ...and the pipeline receives a config typed to the run, which carries no search
        // sections at all — nothing is padded in from any other config.
        val config = assertNotNull(configRepo.findByPipelineRunId(result.value.pipelineRunId, scope))
        assertIs<ValidationRunConfig>(config)
    }

    @Test
    fun `the config handed to the pipeline keeps the docker fields of an image that contains the repository`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)
        val scope = policy.scopeFor(tester)
        val docker = repositoryInImageDockerConfig()
        val result = service.startValidation(tester, scope,
            collectionId = collectionId,
            params = validationParams(),
            envParameters = TEST_ENV_PARAMETERS,
            presetSections = testValidationPresetSections().copy(docker = docker),
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val config = assertIs<ValidationRunConfig>(assertNotNull(configRepo.findByPipelineRunId(result.value.pipelineRunId, scope)))
        assertEquals(docker, config.docker)
    }

    @Test
    fun `the config handed to the pipeline keeps cache housekeeping`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)
        val scope = policy.scopeFor(tester)
        val executionValidation = testCacheHousekeepingConfig()
        val result = service.startValidation(tester, scope,
            collectionId = collectionId,
            params = validationParams(),
            envParameters = TEST_ENV_PARAMETERS,
            presetSections = testValidationPresetSections().copy(executionValidation = executionValidation),
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val config = assertIs<ValidationRunConfig>(assertNotNull(configRepo.findByPipelineRunId(result.value.pipelineRunId, scope)))
        assertEquals(executionValidation, config.executionValidation)
    }

    @Test
    fun `validation builds of a standard preset go to the standard agents`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)

        service.startValidation(tester, policy.scopeFor(tester), collectionId = collectionId, params = validationParams(), envParameters = TEST_ENV_PARAMETERS)

        coVerify(exactly = 1) { teamCityClient.triggerValidationBuild(any(), any(), any(), AgentProfile.STANDARD) }
    }

    @Test
    fun `a standard run is refused more parallel builds than its cap`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 50)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = BatchLimits.STANDARD.maxParallelBuilds + 1),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Error>(result)
        assertContains(result.message, "outside 1..${BatchLimits.STANDARD.maxParallelBuilds}")
    }

    @Test
    fun `a standard run is refused batches larger than its batch ceiling`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = BatchLimits.STANDARD.maxTasksPerBatch + 1)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = 1),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Error>(result)
        assertContains(result.message, "need at least 2 parallel TeamCity builds")
    }

    @Test
    fun `a standard run validates at most a full run capacity`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxTasksToValidate = BatchLimits.STANDARD.maxTasksPerRun + 1),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Error>(result)
        assertContains(result.message, "outside 1..${BatchLimits.STANDARD.maxTasksPerRun}")
    }

    @Test
    fun `a standard run with no build count fills target-sized batches`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 23)
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } returnsMany (1..8).map { "tc-build-$it" }

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = null),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        assertEquals(listOf(12L, 11L), batchSizes().sortedDescending())
    }

    @Test
    fun `start validation rejects an unknown preset name when no sections are sent`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(presetName = "no-such-config"),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Error>(result)
        assertTrue(transaction { PipelineRunsTable.selectAll().empty() })
    }

    @Test
    fun `start validation runs against a snapshot of the config instead of the preset`() = runTest {
        val (presetId, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)

        val result = service.startValidation(tester, policy.scopeFor(tester), collectionId = collectionId, params = validationParams(), envParameters = TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val snapshotId = runConfigId(result.value.pipelineRunId)
        assertNotEquals(presetId, snapshotId)

        val snapshot = transaction {
            ConfigsTable.selectAll().where { ConfigsTable.id eq snapshotId }.single()
        }
        assertFalse(snapshot[ConfigsTable.isPreset])
        assertEquals(PRESET_NAME, snapshot[ConfigsTable.name])
    }

    @Test
    fun `start validation never associates a run with a preset`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 2)

        val result = service.startValidation(tester, policy.scopeFor(tester), collectionId = collectionId, params = validationParams(), envParameters = TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val presetIds = transaction {
            ConfigsTable.selectAll().where { ConfigsTable.isPreset eq true }.map { it[ConfigsTable.id] }
        }
        val runConfigIds = transaction {
            PipelineRunsTable.selectAll().map { it[PipelineRunsTable.configId] }
        }
        assertTrue(runConfigIds.isNotEmpty())
        assertTrue(runConfigIds.none { it in presetIds })
    }

    @Test
    fun `start validation discards the new run and its config snapshot but keeps the dataset if TC fails to start`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } throws RuntimeException("TC unavailable")

        service.startValidation(tester, policy.scopeFor(tester), collectionId = collectionId, params = validationParams(), envParameters = TEST_ENV_PARAMETERS)

        // Only the preset is left: the run's snapshot went with the run.
        val configs = transaction { ConfigsTable.selectAll().toList() }
        assertEquals(1, configs.size)
        val collections = transaction { CollectionsTable.selectAll().toList() }
        assertEquals(1, collections.size)
        val runs = transaction { PipelineRunsTable.selectAll().toList() }
        assertTrue(runs.isEmpty())
    }

    @Test
    fun `start validation does not add validation batches and builds to the db if TC fails to start`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } throws RuntimeException("TC unavailable")

        val result = service.startValidation(tester, policy.scopeFor(tester), collectionId = collectionId, params = validationParams(), envParameters = TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Error>(result)
        val builds = transaction { BuildsTable.selectAll().toList() }
        assertTrue(builds.isEmpty())
        val batches = transaction { ValidationBatchesTable.selectAll().toList() }
        assertTrue(batches.isEmpty())
        val tasksWithBatchId = transaction {
            TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.collectionId eq collectionId }
                .filter { it[TaskInstancesTable.batchId] != null }
                .toList()
        }
        assertTrue(tasksWithBatchId.isEmpty())
    }

    @Test
    fun `start validation removes only failed batches when some TC builds succeed and others fail`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 3)
        val buildIds = listOf(TC_BUILD_ID_1, TC_BUILD_ID_2, TC_BUILD_ID_3)
        var callCount = 0
        coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } coAnswers {
            val index = callCount++
            if (index == 1) throw RuntimeException("TC failure") else buildIds[index]
        }

        val result = service.startValidation(tester, policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams(maxParallelTeamCityBuilds = 3),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val batches = transaction { ValidationBatchesTable.selectAll().toList() }
        assertEquals(2, batches.size)
        val unassignedTasks = transaction {
            TaskInstancesTable.selectAll()
                .where { (TaskInstancesTable.status eq "PENDING") and TaskInstancesTable.batchId.isNull() }
                .toList()
        }
        assertEquals(1, unassignedTasks.size)

        val builds = transaction {
            BuildsTable.selectAll().toList()
        }
        assertEquals(2, builds.size)
    }

    @Test
    fun `when first request fails because TC fails to start it can be retried by calling function again with same args`() =
        runTest {
            val (_, collectionId) = setUpPresetAndCollection()
            insertPendingTasks(collectionId, count = 1)
            coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } throws RuntimeException("TC unavailable")
            service.startValidation(tester, policy.scopeFor(tester), collectionId = collectionId, params = validationParams(), envParameters = TEST_ENV_PARAMETERS)

            coEvery { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) } returns TC_BUILD_ID_1
            val retryResult = service.startValidation(tester, policy.scopeFor(tester), collectionId = collectionId, params = validationParams(), envParameters = TEST_ENV_PARAMETERS)

            assertIs<ServiceResult.Success<StartedRun>>(retryResult)
            val builds = transaction { BuildsTable.selectAll().toList() }
            assertEquals(1, builds.size)

            val tasksWithBatchId = transaction {
                TaskInstancesTable.selectAll()
                    .where { TaskInstancesTable.collectionId eq collectionId }
                    .filter { it[TaskInstancesTable.batchId] != null }
                    .toList()
            }
            assertEquals(1, tasksWithBatchId.size)
        }

    @Test
    fun `a pending task accepted before under the run's strategy is completed without a build`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 2)
        val accepted = testAcceptedOutcome("task-$collectionId-1")
        shareAcceptance(accepted)

        val result = service.startValidation(tester, policy.scopeFor(tester), collectionId = collectionId, params = validationParams(), envParameters = TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Success<StartedRun>>(result)
        assertEquals(listOf(TC_BUILD_ID_1), result.value.launchedBuildIds)
        assertContains(assertNotNull(result.value.toResponse().message), "1 out of 2 tasks were already accepted")
        val tasks = taskInstanceRepo.findByCollectionId(collectionId, OwnerScope.All, page = Page.UNBOUNDED).associateBy { it.instanceId }
        val reused = tasks.getValue(accepted.taskInstanceId)
        assertEquals(TaskStatus.SUCCESS, reused.status)
        assertEquals(accepted.tests.failToPass, reused.failToPass)
        assertEquals(accepted.environment.dockerFileContent, reused.dockerFileContent)
        assertEquals(ValidationStrategy.SWE_BENCH, reused.validationStrategy)
        assertEquals(listOf(1L), batchSizes(), "only the task never accepted goes to a build")
    }

    @Test
    fun `no build is launched when every pending task was accepted before`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 1)
        shareAcceptance(testAcceptedOutcome("task-$collectionId-1"))

        val result = service.startValidation(tester, policy.scopeFor(tester), collectionId = collectionId, params = validationParams(), envParameters = TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Success<StartedRun>>(result)
        assertTrue(result.value.launchedBuildIds.isEmpty())
        assertNotNull(result.value.toResponse().message)
        coVerify(exactly = 0) { teamCityClient.triggerValidationBuild(any(), any(), any(), any()) }
        assertEquals(TaskStatus.SUCCESS, taskInstanceRepo.findByCollectionId(collectionId, OwnerScope.All, page = Page.UNBOUNDED).single().status)
    }

    @Test
    fun `a run that pushes images launches a build to bake a task accepted without an image, and validates nothing again`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection(imageSavingMethod = ImageSavingMethod.PUSH)
        insertPendingTasks(collectionId, count = 1)
        val taskId = "task-$collectionId-1"
        val report = testExecutionReport()
        shareAcceptance(testAcceptedOutcome(taskId), report)

        val result = service.startValidation(tester, policy.scopeFor(tester), collectionId = collectionId, params = validationParams(), envParameters = TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Success<StartedRun>>(result)
        assertEquals(listOf(TC_BUILD_ID_1), result.value.launchedBuildIds)
        assertContains(assertNotNull(result.value.toResponse().message), "only their image is baked")
        val task = taskInstanceRepo.findByCollectionId(collectionId, OwnerScope.All, page = Page.UNBOUNDED).single()
        assertEquals(TaskStatus.PENDING, task.status)
        assertEquals(report, task.executionValidationReport)
        assertEquals(listOf(1L), batchSizes())
        val batchId = transaction { ValidationBatchesTable.selectAll().single()[ValidationBatchesTable.id] }
        assertEquals(taskId, taskInstanceRepo.claimNextTaskInstance(batchId, ValidationStage.IMAGE_BAKE, scope = OwnerScope.All)?.instanceId)
    }

    @Test
    fun `a run that does not reuse existing tasks validates the accepted ones again`() = runTest {
        val (_, collectionId) = setUpPresetAndCollection()
        insertPendingTasks(collectionId, count = 2)
        shareAcceptance(testAcceptedOutcome("task-$collectionId-1"))

        val result = service.startValidation(
            tester,
            policy.scopeFor(tester),
            collectionId = collectionId,
            params = validationParams().copy(reuseExistingTasks = false),
            envParameters = TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        assertNull(result.value.toResponse().message)
        assertEquals(listOf(2L), batchSizes())
        assertTrue(taskInstanceRepo.findByCollectionId(collectionId, OwnerScope.All, page = Page.UNBOUNDED).all { it.status == TaskStatus.PENDING })
        assertEquals(false, runRepo.findById(result.value.pipelineRunId, OwnerScope.All)?.parameters?.reuseExistingTasks)
    }

    private fun runConfigId(runId: String): String = transaction {
        PipelineRunsTable.selectAll()
            .where { PipelineRunsTable.id eq runId }
            .single()[PipelineRunsTable.configId]
    }

    private suspend fun setUpPresetAndCollection(
        imageSavingMethod: ImageSavingMethod = ImageSavingMethod.NONE,
    ): Pair<String, String> {
        val request = testSavePresetRequest(name = PRESET_NAME, imageSavingMethod = imageSavingMethod)
        val preset = configRepo.createPresetFromRequest(request, ownerId = tester.id, ownerEmail = tester.email)
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        return preset.id to collection.id
    }

    private fun batchSizes(): List<Long> = transaction {
        ValidationBatchesTable.selectAll().map { it[ValidationBatchesTable.id] }.map { batchId ->
            TaskInstancesTable.selectAll().where { TaskInstancesTable.batchId eq batchId }.count()
        }
    }

    private suspend fun insertPendingTasks(
        collectionId: String,
        count: Int,
        instancePrefix: String = "task",
        firstPrNumber: Int = 1,
    ) {
        val items = (1..count).map { i ->
            taskInstanceItem(instanceId = "$instancePrefix-$collectionId-$i", prNumber = firstPrNumber + i - 1)
        }
        taskInstanceRepo.saveAll(collectionId, items)
    }

    private suspend fun insertNonPendingTasks(collectionId: String, count: Int) {
        val items = (1..count).map { i ->
            taskInstanceItem(instanceId = "non-pending-$collectionId-$i", prNumber = 1000 + i)
        }
        taskInstanceRepo.saveAll(collectionId, items)
        transaction {
            val nonPendingIds = TaskInstancesTable.selectAll()
                .where { TaskInstancesTable.collectionId eq collectionId }
                .filter { it[TaskInstancesTable.status] == "PENDING" }
                .filter { it[TaskInstancesTable.taskInstanceId].startsWith("non-pending-") }
                .map { it[TaskInstancesTable.id] }
            for (id in nonPendingIds) {
                TaskInstancesTable.update({ TaskInstancesTable.id eq id }) { row ->
                    row[status] = "RUNNING"
                }
            }
        }
    }

    private fun taskInstanceItem(instanceId: String, prNumber: Int) = TaskInstance(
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

    private fun validationParams(
        presetName: String = PRESET_NAME,
        maxTasksToValidate: Int? = null,
        maxParallelTeamCityBuilds: Int? = 1,
    ) = PipelineRunParameters(
        presetName = presetName,
        searchParameters = null,
        validationParameters = ValidationParameters(
            maxTasksToValidate = maxTasksToValidate,
            maxParallelTeamCityBuilds = maxParallelTeamCityBuilds,
        ),
        specificCommitHashes = emptyList(),
        specificPrNumbers = emptyList(),
        specificRepoIdentifiers = emptyList(),
    )

    private fun orchestratorService(
        smokeModeEnabled: Boolean = false,
        tokenVerifier: RunTokenVerifier = RunTokenVerifier.ACCEPT_ALL,
        defaultEnvParameters: RunEnvParameters = TEST_ENV_PARAMETERS,
    ) = OrchestratorService(
        runRepo = runRepo,
        batchRepo = batchRepo,
        buildRepo = buildRepo,
        collectionRepo = collectionRepo,
        configRepo = configRepo,
        taskInstanceRepo = taskInstanceRepo,
        executionValidationMemoryRepo = mockk(relaxed = true),
        teamCityClient = teamCityClient,
        smokeModeEnabled = smokeModeEnabled,
        defaultEnvParameters = defaultEnvParameters,
        tokenVerifier = tokenVerifier,
    )
}
