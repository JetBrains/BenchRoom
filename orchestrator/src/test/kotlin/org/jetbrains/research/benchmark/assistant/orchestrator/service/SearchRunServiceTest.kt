package org.jetbrains.research.benchmark.assistant.orchestrator.service
import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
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
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DEFAULT_JIRA_URL
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.IssueSystemId
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.orchestrator.TEST_ENV_PARAMETERS
import org.jetbrains.research.benchmark.assistant.orchestrator.TEST_BUILD_CONFIG_ID
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.testSearchPresetSections
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.SearchRunConfig
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.*
import org.jetbrains.research.benchmark.assistant.common.model.domain.PipelineRunParameters
import org.jetbrains.research.benchmark.assistant.common.model.domain.SearchParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.StartedRun
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.*
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.TeamCityClient
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SearchRunServiceTest {

    private lateinit var userRepo: UserRepository
    private lateinit var policy: VisibilityPolicy
    private lateinit var tester: CallerIdentity.User

    private lateinit var configRepo: ConfigRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var runRepo: PipelineRunRepository
    private lateinit var buildRepo: BuildRepository
    private lateinit var teamCityClient: TeamCityClient
    private lateinit var service: OrchestratorService

    companion object {
        private const val PRESET_NAME = "my-preset"
        private const val COLLECTION_TAG = "my-tag"
        private const val TC_BUILD_ID = "tc-build-1"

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
        teamCityClient = mockk()
        every { teamCityClient.buildConfigId } returns TEST_BUILD_CONFIG_ID
        coEvery { teamCityClient.triggerSearchBuild(any(), any()) } returns TC_BUILD_ID
        service = orchestratorService()
    }

    @Test
    fun `start search succeeds with preset name and collection tag`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)

        val result =
            service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME), TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Success<StartedRun>>(result)
    }

    @Test
    fun `worker build status updates are exposed`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val result = service.startSearch(
            tester,
            policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME),
            TEST_ENV_PARAMETERS,
        )
        val run = assertIs<ServiceResult.Success<StartedRun>>(result).value

        val runService = PipelineRunService(
            runRepo,
            BuildRepository(Dispatchers.IO),
            TaskInstanceRepository(Dispatchers.IO),
        )

        assertTrue(service.updateBuildState(TC_BUILD_ID, BuildState.RUNNING, null, OwnerScope.All))
        assertEquals(ValidationJobStatus.RUNNING, runService.getValidationJobs(run.pipelineRunId, OwnerScope.All).single().status)

        assertTrue(service.updateBuildState(TC_BUILD_ID, BuildState.FINISHED, null, OwnerScope.All))
        assertEquals(ValidationJobStatus.SUCCESS, runService.getValidationJobs(run.pipelineRunId, OwnerScope.All).single().status)
    }

    @Test
    fun `smoke search is rejected when the environment has not enabled it`() = runTest {
        val result = service.startSearch(
            tester,
            policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME),
            smokeMode = true,
        )

        assertIs<ServiceResult.Error>(result)
        assertContains(result.message, "not enabled")
    }

    @Test
    fun `enabled smoke search needs no external credentials`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val smokeService = orchestratorService(smokeModeEnabled = true)

        val result = smokeService.startSearch(
            tester,
            policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME),
            envParameters = null,
            smokeMode = true,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val forwarded = slot<RunEnvParameters>()
        coVerify { teamCityClient.triggerSearchBuild(any(), capture(forwarded)) }
        assertTrue(forwarded.captured.smokeMode)
        assertTrue(forwarded.captured.githubToken.isBlank())
        assertTrue(forwarded.captured.litellmToken.isBlank())
    }

    @Test
    fun `start search creates a new collection if it does not exist with the collection tag`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)

        service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME), TEST_ENV_PARAMETERS)

        val collections = collectionRepo.findByTag(COLLECTION_TAG, OwnerScope.All)
        assertEquals(1, collections.size)
        assertEquals(COLLECTION_TAG, collections.single().tag)
    }

    @Test
    fun `start search is refused with a blank new collection tag`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)

        for (tag in listOf("", "   ")) {
            val result = service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.CreateNew(tag), searchParams(presetName = PRESET_NAME), TEST_ENV_PARAMETERS)

            assertContains(assertIs<ServiceResult.Error>(result).message, "collectionTag must not be blank")
        }
        assertEquals(emptyList(), transaction { CollectionsTable.selectAll().toList() })
        assertTrue(transaction { PipelineRunsTable.selectAll().empty() })
        assertEquals(1, transaction { ConfigsTable.selectAll().count() }, "only the preset is left")
    }

    // A name the caller already owns has to be picked by id; CreateNew never silently reuses it.
    @Test
    fun `start search rejects creating a collection with a tag the caller already owns`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        assertNotNull(collectionRepo.createIfTagFree(COLLECTION_TAG, ownerId = tester.id, ownerEmail = tester.email))

        val result = service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME), TEST_ENV_PARAMETERS)

        assertEquals(ErrorKind.Conflict, assertIs<ServiceResult.Error>(result).kind)
        assertEquals(1, transaction { CollectionsTable.selectAll().count() })
        assertTrue(transaction { PipelineRunsTable.selectAll().empty() })
        assertEquals(1, transaction { ConfigsTable.selectAll().count() }, "only the preset is left")
        coVerify(exactly = 0) { teamCityClient.triggerSearchBuild(any(), any()) }
    }

    @Test
    fun `start search adds runs to an existing collection picked by id`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        // Distinct ids per call: builds.id is a primary key, so the shared stub would collide.
        coEvery { teamCityClient.triggerSearchBuild(any(), any()) } returnsMany listOf("$TC_BUILD_ID-1", "$TC_BUILD_ID-2")

        val first = service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME), TEST_ENV_PARAMETERS)
        val collectionId = assertIs<ServiceResult.Success<StartedRun>>(first).value.collectionId
        val second = service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.UseExisting(collectionId), searchParams(presetName = PRESET_NAME), TEST_ENV_PARAMETERS)

        assertEquals(collectionId, assertIs<ServiceResult.Success<StartedRun>>(second).value.collectionId)
        assertEquals(1, transaction { CollectionsTable.selectAll().count() })
        assertEquals(2, transaction { PipelineRunsTable.selectAll().count() })
    }

    @Test
    fun `start search rejects an unknown collection id`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)

        val result = service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.UseExisting("no-such-collection"), searchParams(presetName = PRESET_NAME), TEST_ENV_PARAMETERS)

        assertEquals(ErrorKind.NotFound, assertIs<ServiceResult.Error>(result).kind)
        assertTrue(transaction { PipelineRunsTable.selectAll().empty() })
        assertEquals(1, transaction { ConfigsTable.selectAll().count() }, "only the preset is left")
    }

    // Outside the caller's scope a collection is indistinguishable from one that does not exist.
    @Test
    fun `start search cannot add to another user's collection`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val other = testCaller(userRepo, email = "other@example.com")
        val othersCollection = assertNotNull(collectionRepo.createIfTagFree(COLLECTION_TAG, ownerId = other.id, ownerEmail = other.email))

        val result = service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.UseExisting(othersCollection.id), searchParams(presetName = PRESET_NAME), TEST_ENV_PARAMETERS)

        assertEquals(ErrorKind.NotFound, assertIs<ServiceResult.Error>(result).kind)
        assertTrue(transaction { PipelineRunsTable.selectAll().empty() })
        assertEquals(1, transaction { ConfigsTable.selectAll().count() }, "only the preset is left")
    }

    @Test
    fun `start search stores user parameters`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val params = searchParams(presetName = PRESET_NAME, maxTasksToFind = 42)

        val result = service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.CreateNew(COLLECTION_TAG), params, TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val run = runRepo.findById(result.value.pipelineRunId, OwnerScope.All)
        assertNotNull(run)
        assertEquals(42, run.parameters?.searchParameters?.maxTasksToFind)
        assertEquals(PRESET_NAME, run.parameters?.presetName)
        assertEquals(COLLECTION_TAG, run.collection.tag)
    }

    @Test
    fun `start search queues 1 TeamCity search build with the correct parameters`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)

        val result =
            service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME), TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Success<StartedRun>>(result)
        coVerify(exactly = 1) { teamCityClient.triggerSearchBuild(result.value.pipelineRunId, any()) }
        assertEquals(listOf(TC_BUILD_ID), result.value.launchedBuildIds)
    }

    @Test
    fun `start search creates queued build record in the db`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)

        val result =
            service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME), TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val build = transaction {
            BuildsTable.selectAll()
                .where { BuildsTable.id eq TC_BUILD_ID }
                .singleOrNull()
        }
        assertNotNull(build)
        assertEquals(TEST_BUILD_CONFIG_ID, build[BuildsTable.buildConfigId])
        assertEquals(BuildState.QUEUED.name, build[BuildsTable.status])
        assertEquals(result.value.pipelineRunId, build[BuildsTable.pipelineRunId])
    }

    @Test
    fun `start search does not create a build record in the db if triggering TC build failed`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        coEvery { teamCityClient.triggerSearchBuild(any(), any()) } throws RuntimeException("TC unavailable")

        val result =
            service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME), TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Error>(result)
        val builds = transaction { BuildsTable.selectAll().toList() }
        assertTrue(builds.isEmpty())
    }

    @Test
    fun `start search discards the run and its config snapshot but keeps the dataset, if triggering TC build failed`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        coEvery { teamCityClient.triggerSearchBuild(any(), any()) } throws RuntimeException("TC unavailable")

        service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME), TEST_ENV_PARAMETERS)

        // Only the preset is left: the run's snapshot went with the run.
        val configs = transaction { ConfigsTable.selectAll().toList() }
        assertEquals(1, configs.size)
        val collections = transaction { CollectionsTable.selectAll().toList() }
        assertEquals(1, collections.size)
        val runs = transaction { PipelineRunsTable.selectAll().toList() }
        assertTrue(runs.isEmpty())
    }

    @Test
    fun `start search stores the sections sent with the request as the run's own config`() = runTest {
        val result = service.startSearch(tester, policy.scopeFor(tester), 
            collectionTarget = CollectionTarget.CreateNew(COLLECTION_TAG),
            params = searchParams(),
            envParameters = TEST_ENV_PARAMETERS,
            presetSections = testSearchPresetSections(),
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val runConfigId = runConfigId(result.value.pipelineRunId)
        val stored = transaction {
            ConfigsTable.selectAll().where { ConfigsTable.id eq runConfigId }.single()
        }
        assertFalse(stored[ConfigsTable.isPreset])
        // The run is reported as running the config it was named after, not this stored copy.
        assertEquals(PRESET_NAME, stored[ConfigsTable.name])

        // No preset was involved at all: the run's config is the only config in the database.
        assertEquals(1, transaction { ConfigsTable.selectAll().count() })
    }

    @Test
    fun `the config handed to the pipeline carries the fixed dataset path`() = runTest {
        val scope = policy.scopeFor(tester)
        val result = service.startSearch(tester, scope,
            collectionTarget = CollectionTarget.CreateNew(COLLECTION_TAG),
            params = searchParams(),
            envParameters = TEST_ENV_PARAMETERS,
            presetSections = testSearchPresetSections(),
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val config = assertNotNull(configRepo.findByPipelineRunId(result.value.pipelineRunId, scope))
        assertEquals(
            "dataset", config.params.datasetPath,
            message = "An orchestrated run has no configurable dataset path; the orchestrator pins it"
        )
    }

    @Test
    fun `start search yields a search-typed config with no validation sections`() = runTest {
        val scope = policy.scopeFor(tester)
        val result = service.startSearch(tester, scope,
            collectionTarget = CollectionTarget.CreateNew(COLLECTION_TAG),
            params = searchParams(),
            envParameters = TEST_ENV_PARAMETERS,
            presetSections = testSearchPresetSections(),
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        // The request carried no validation envParameters, so none are stored against the run...
        val storedRunConfigId = runConfigId(result.value.pipelineRunId)
        assertEquals(
            0, transaction {
                ExecutionValidationConfigsTable.selectAll()
                    .where { ExecutionValidationConfigsTable.configId eq storedRunConfigId }
                    .count()
            },
            message = "Search runs should not store validation sections"
        )
        // ...and the pipeline receives a config typed to the run, which carries no validation
        // sections at all — nothing is padded in from any other config.
        val config = assertNotNull(configRepo.findByPipelineRunId(result.value.pipelineRunId, scope))
        assertIs<SearchRunConfig>(config)
    }

    @Test
    fun `start search prefers the sections in the request over the preset of that name`() = runTest {
        val preset = testSavePresetRequest(name = PRESET_NAME)
        configRepo.createPresetFromRequest(preset.copy(main = preset.main.copy(codeChangeCutoffMonths = 99)), ownerId = tester.id, ownerEmail = tester.email)
        val sent = testSearchPresetSections()

        val result = service.startSearch(tester, policy.scopeFor(tester), 
            collectionTarget = CollectionTarget.CreateNew(COLLECTION_TAG),
            params = searchParams(presetName = PRESET_NAME),
            envParameters = TEST_ENV_PARAMETERS,
            presetSections = sent,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val storedRunConfigId = runConfigId(result.value.pipelineRunId)
        // Named after the config it came from, but storing the envParameters that were sent.
        assertEquals(PRESET_NAME, transaction {
            ConfigsTable.selectAll().where { ConfigsTable.id eq storedRunConfigId }.single()[ConfigsTable.name]
        })
        assertEquals(sent.main.codeChangeCutoffMonths, transaction {
            MainConfigsTable.selectAll()
                .where { MainConfigsTable.configId eq storedRunConfigId }
                .single()[MainConfigsTable.codeChangeCutoffMonths]
        })
    }

    @Test
    fun `start search runs against a snapshot of the config instead of the preset`() = runTest {
        val preset = configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)

        val result =
            service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME), TEST_ENV_PARAMETERS)

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val snapshotId = runConfigId(result.value.pipelineRunId)
        assertNotEquals(preset.id, snapshotId)

        val snapshot = transaction {
            ConfigsTable.selectAll().where { ConfigsTable.id eq snapshotId }.single()
        }
        assertFalse(snapshot[ConfigsTable.isPreset])
        // The snapshot keeps the preset's name so the run still shows where it came from.
        assertEquals(PRESET_NAME, snapshot[ConfigsTable.name])
    }

    @Test
    fun `start search rejects an unknown preset name when no sections are sent`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)

        val result =
            service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = "no-such-config"), TEST_ENV_PARAMETERS)

        assertEquals(ErrorKind.NotFound, assertIs<ServiceResult.Error>(result).kind)
        // Nothing was created for the rejected request: the preset is the only config.
        assertTrue(transaction { PipelineRunsTable.selectAll().empty() })
        assertTrue(transaction { CollectionsTable.selectAll().empty() })
        assertEquals(1, transaction { ConfigsTable.selectAll().count() })
    }

    // Resolve the requested preset before reporting any missing credentials.
    @Test
    fun `start search reports an unknown preset before missing credentials`() = runTest {
        val result = service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.CreateNew(COLLECTION_TAG),
            searchParams(presetName = "no-such-config"),
            RunEnvParameters(githubToken = SecretToken("")),
        )

        val error = assertIs<ServiceResult.Error>(result)
        assertEquals(ErrorKind.NotFound, error.kind)
        assertContains(error.message, "no-such-config")
    }

    @Test
    fun `start search gives every run its own snapshot and never references a preset`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        coEvery { teamCityClient.triggerSearchBuild(any(), any()) } returnsMany listOf(TC_BUILD_ID, "tc-build-2")

        service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.CreateNew("tag-a"), searchParams(presetName = PRESET_NAME), TEST_ENV_PARAMETERS)
        service.startSearch(tester, policy.scopeFor(tester), CollectionTarget.CreateNew("tag-b"), searchParams(presetName = PRESET_NAME), TEST_ENV_PARAMETERS)

        val presetIds = transaction {
            ConfigsTable.selectAll().where { ConfigsTable.isPreset eq true }.map { it[ConfigsTable.id] }
        }
        val runConfigIds = transaction {
            PipelineRunsTable.selectAll().map { it[PipelineRunsTable.configId] }
        }
        assertEquals(2, runConfigIds.size)
        assertEquals(2, runConfigIds.distinct().size)
        assertTrue(runConfigIds.none { it in presetIds })
    }

    @Test
    fun `start search rejects blank credentials when no default is configured`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)

        val result = service.startSearch(tester, policy.scopeFor(tester), 
            CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME),
            RunEnvParameters(githubToken = SecretToken("")),
        )

        assertIs<ServiceResult.Error>(result)
    }

    @Test
    fun `start search is refused without triggering a build when a token fails its check`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val rejecting = orchestratorService(tokenVerifier = { token, _ -> if (token == RunToken.GitHub) "HTTP 401" else null })

        val result = rejecting.startSearch(tester, policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG),
            searchParams(presetName = PRESET_NAME),
            TEST_ENV_PARAMETERS,
        )

        assertIs<ServiceResult.Error>(result)
        assertEquals("Couldn't verify the GitHub token (HTTP 401). Check it in Settings or try again later.", result.message)
        assertEquals(ErrorCodes.TOKEN_CHECK_FAILED, result.code)
        coVerify(exactly = 0) { teamCityClient.triggerSearchBuild(any(), any()) }
        assertEquals(0L, transaction { PipelineRunsTable.selectAll().count() })
    }

    @Test
    fun `every issue-provider and GitHub token that fails its check is named in the one refusal`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val rejecting = orchestratorService(tokenVerifier = { token, _ ->
            when (token) {
                RunToken.GitHub -> "no answer from the server: timeout"
                is RunToken.YouTrack -> "HTTP 401"
                else -> null
            }
        })

        val result = rejecting.startSearch(tester, policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG),
            searchParams(presetName = PRESET_NAME),
            RunEnvParameters(
                githubToken = SecretToken("gh"),
                youtrackToken = SecretToken("yt"),
                litellmToken = SecretToken("llm"),
                litellmBaseUrl = "https://litellm.example.invalid",
            ),
            presetSections = testSearchPresetSections(issueSystem = IssueSystemId.YOUTRACK),
        )

        val error = assertIs<ServiceResult.Error>(result)
        assertContains(error.message, "YouTrack token (HTTP 401)")
        assertContains(error.message, "GitHub token (no answer from the server: timeout)")
    }

    @Test
    fun `start search verifies the LiteLLM token and the GitHub token`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val checked = mutableListOf<RunToken>()
        val recording = orchestratorService(tokenVerifier = { token, env ->
            assertEquals("sk-lite", env.litellmToken.reveal())
            checked += token
            null
        })

        val result = recording.startSearch(tester, policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG),
            searchParams(presetName = PRESET_NAME),
            RunEnvParameters(githubToken = SecretToken("gh"), litellmToken = SecretToken("sk-lite")),
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        assertEquals(setOf(RunToken.Llm, RunToken.GitHub), checked.toSet())
    }

    @Test
    fun `a search reading YouTrack issues verifies the YouTrack token`() = runTest {
        val checked = recordTokensCheckedBySearch(
            issueSystem = IssueSystemId.YOUTRACK,
            envParameters = TEST_ENV_PARAMETERS.copy(youtrackToken = SecretToken("yt")),
        )

        assertTrue(RunToken.YouTrack("https://youtrack.example.invalid") in checked)
    }

    @Test
    fun `a search reading Jira issues verifies the Jira token it was given`() = runTest {
        val checked = recordTokensCheckedBySearch(
            issueSystem = IssueSystemId.JIRA,
            envParameters = TEST_ENV_PARAMETERS.copy(jiraToken = SecretToken("jira")),
        )

        assertTrue(RunToken.Jira(DEFAULT_JIRA_URL) in checked)
    }

    @Test
    fun `a search reading Jira issues without a Jira token starts and reads them anonymously`() = runTest {
        val checked = recordTokensCheckedBySearch(issueSystem = IssueSystemId.JIRA, envParameters = TEST_ENV_PARAMETERS)

        assertTrue(checked.none { it is RunToken.Jira })
    }

    private suspend fun recordTokensCheckedBySearch(issueSystem: IssueSystemId, envParameters: RunEnvParameters): List<RunToken> {
        val checked = mutableListOf<RunToken>()
        val recording = orchestratorService(tokenVerifier = { token, _ ->
            checked += token
            null
        })

        val result = recording.startSearch(tester, policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG),
            searchParams(presetName = PRESET_NAME),
            envParameters = envParameters,
            presetSections = testSearchPresetSections(issueSystem = issueSystem),
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        return checked
    }

    @Test
    fun `start search falls back to default GitHub and LiteLLM credentials when request omits them`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val serviceWithDefaults = orchestratorService(
            defaultEnvParameters = RunEnvParameters(
                githubToken = SecretToken("env-github-token"),
                litellmToken = SecretToken("env-litellm-key"),
                litellmBaseUrl = "https://litellm.example.invalid",
            ),
        )

        val result = serviceWithDefaults.startSearch(tester, policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME),
            envParameters = null,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val forwarded = slot<RunEnvParameters>()
        coVerify { teamCityClient.triggerSearchBuild(any(), capture(forwarded)) }
        assertEquals("env-github-token", forwarded.captured.githubToken.reveal())
        assertEquals("env-litellm-key", forwarded.captured.litellmToken.reveal())
        assertEquals("https://litellm.example.invalid", forwarded.captured.litellmBaseUrl)
    }


    @Test
    fun `start search forwards the LiteLLM key and base URL to TeamCity`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)

        val result = service.startSearch(tester, policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME),
            envParameters = RunEnvParameters(
                githubToken = SecretToken("gh"),
                litellmToken = SecretToken("sk-lite"),
                litellmBaseUrl = "https://litellm.test/",
            ),
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val forwarded = slot<RunEnvParameters>()
        coVerify { teamCityClient.triggerSearchBuild(any(), capture(forwarded)) }
        assertEquals("sk-lite", forwarded.captured.litellmToken.reveal())
        assertEquals("https://litellm.test/", forwarded.captured.litellmBaseUrl)
    }

    @Test
    fun `start search falls back to the environment LiteLLM key when the request omits it`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val serviceWithDefaults = orchestratorService(
            defaultEnvParameters = RunEnvParameters(
                githubToken = SecretToken("env-github-token"),
                litellmToken = SecretToken("env-litellm-key"),
                litellmBaseUrl = "https://env-litellm.test/",
            ),
        )

        val result = serviceWithDefaults.startSearch(tester, policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME),
            envParameters = null,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val forwarded = slot<RunEnvParameters>()
        coVerify { teamCityClient.triggerSearchBuild(any(), capture(forwarded)) }
        assertEquals("env-litellm-key", forwarded.captured.litellmToken.reveal())
        assertEquals("https://env-litellm.test/", forwarded.captured.litellmBaseUrl)
    }

    @Test
    fun `start search rejects a request without a GitHub token and creates nothing`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val serviceWithoutDefaults = orchestratorService(defaultEnvParameters = RunEnvParameters())

        val result = serviceWithoutDefaults.startSearch(tester, policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME),
            RunEnvParameters(),
        )

        val error = assertIs<ServiceResult.Error>(result)
        assertEquals(ErrorKind.Invalid, error.kind)
        assertContains(error.message, "githubToken")
        assertTrue(transaction { PipelineRunsTable.selectAll().empty() })
        coVerify(exactly = 0) { teamCityClient.triggerSearchBuild(any(), any()) }
    }

    @Test
    fun `start search reading YouTrack issues requires an instance URL`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val checkedTokens = mutableListOf<RunToken>()
        val configuredService = orchestratorService(tokenVerifier = { token, _ -> checkedTokens += token; null })

        val result = configuredService.startSearch(
            tester,
            policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG),
            searchParams(presetName = PRESET_NAME),
            TEST_ENV_PARAMETERS,
            presetSections = testSearchPresetSections(issueSystem = IssueSystemId.YOUTRACK, issueSystemUrl = null),
        )

        val error = assertIs<ServiceResult.Error>(result)
        assertContains(error.message, "issue_system.url")
        assertTrue(checkedTokens.isEmpty())
        coVerify(exactly = 0) { teamCityClient.triggerSearchBuild(any(), any()) }
    }


    @Test
    fun `start search reading YouTrack issues rejects a request without a YouTrack token and creates nothing`() = runTest {
        val result = service.startSearch(tester, policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME),
            RunEnvParameters(githubToken = SecretToken("gh")),
            presetSections = testSearchPresetSections(issueSystem = IssueSystemId.YOUTRACK),
        )

        val error = assertIs<ServiceResult.Error>(result)
        assertEquals(ErrorKind.Invalid, error.kind)
        assertContains(error.message, "youtrackToken")
        assertTrue(transaction { PipelineRunsTable.selectAll().empty() })
        coVerify(exactly = 0) { teamCityClient.triggerSearchBuild(any(), any()) }
    }

    @Test
    fun `start search reading YouTrack issues accepts the environment YouTrack token`() = runTest {
        val serviceWithDefaults = orchestratorService(
            defaultEnvParameters = RunEnvParameters(youtrackToken = SecretToken("env-youtrack-token")),
        )

        val result = serviceWithDefaults.startSearch(tester, policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME),
            RunEnvParameters(githubToken = SecretToken("gh")),
            presetSections = testSearchPresetSections(issueSystem = IssueSystemId.YOUTRACK),
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val forwarded = slot<RunEnvParameters>()
        coVerify { teamCityClient.triggerSearchBuild(any(), capture(forwarded)) }
        assertEquals("env-youtrack-token", forwarded.captured.youtrackToken.reveal())
    }

    @Test
    fun `start search accepts the environment GitHub token when the request has none`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val serviceWithDefaults = orchestratorService(
            defaultEnvParameters = RunEnvParameters(githubToken = SecretToken("env-github-token")),
        )

        val result = serviceWithDefaults.startSearch(tester, policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME),
            RunEnvParameters(),
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        val forwarded = slot<RunEnvParameters>()
        coVerify { teamCityClient.triggerSearchBuild(any(), capture(forwarded)) }
        assertEquals("env-github-token", forwarded.captured.githubToken.reveal())
    }

    @Test
    fun `start search forwards the user's Jira credentials to TeamCity`() = runTest {
        configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val envParameters = TEST_ENV_PARAMETERS.copy(
            jiraToken = SecretToken("jira"),
        )

        val result = service.startSearch(tester, policy.scopeFor(tester),
            CollectionTarget.CreateNew(COLLECTION_TAG), searchParams(presetName = PRESET_NAME),
            envParameters = envParameters,
        )

        assertIs<ServiceResult.Success<StartedRun>>(result)
        coVerify(exactly = 1) { teamCityClient.triggerSearchBuild(any(), envParameters) }
    }

    private fun runConfigId(runId: String): String = transaction {
        PipelineRunsTable.selectAll()
            .where { PipelineRunsTable.id eq runId }
            .single()[PipelineRunsTable.configId]
    }

    private fun searchParams(
        presetName: String = PRESET_NAME,
        maxTasksToFind: Int = 10,
    ) = PipelineRunParameters(
        presetName = presetName,
        searchParameters = SearchParameters(maxTasksToFind = maxTasksToFind),
        validationParameters = null,
    )

    private fun orchestratorService(
        defaultEnvParameters: RunEnvParameters = TEST_ENV_PARAMETERS,
        smokeModeEnabled: Boolean = false,
        tokenVerifier: RunTokenVerifier = RunTokenVerifier.ACCEPT_ALL,
    ) =
        OrchestratorService(
            runRepo = runRepo,
            batchRepo = mockk(relaxed = true),
            buildRepo = buildRepo,
            collectionRepo = collectionRepo,
            configRepo = configRepo,
            taskInstanceRepo = mockk(relaxed = true),
            executionValidationMemoryRepo = mockk(relaxed = true),
            teamCityClient = teamCityClient,
            defaultEnvParameters = defaultEnvParameters,
            smokeModeEnabled = smokeModeEnabled,
            tokenVerifier = tokenVerifier,
        )
}
