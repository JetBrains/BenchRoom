package org.jetbrains.research.benchmark.assistant.orchestrator.api
import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.testCollection
import org.jetbrains.research.benchmark.assistant.orchestrator.createPresetFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.testCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.TokenVerifier
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.configureAuth
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.UserRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.service.SharedPoolVisibilityPolicy
import org.jetbrains.research.benchmark.assistant.orchestrator.service.VisibilityPolicy

import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.common.model.domain.PipelineRunParameters
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RunType
import org.jetbrains.research.benchmark.assistant.common.model.domain.SearchParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.CollectionRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.ConfigRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.PipelineRunRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.service.PipelineRunService
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.testSearchPresetSections
import org.jetbrains.research.benchmark.assistant.orchestrator.updatePresetFromRequest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The run endpoints report a run's config by the name of the preset it was started from, which is
 * the only handle a reader has on "what was this run configured with". These drive the real
 * repositories over HTTP so the answer is the one a client actually receives.
 */
class RunPresetNameEndpointTest {

    private lateinit var userRepo: UserRepository
    private lateinit var policy: VisibilityPolicy
    private lateinit var tester: CallerIdentity.User

    private lateinit var configRepo: ConfigRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var runRepo: PipelineRunRepository

    companion object {
        private const val PRESET_NAME = "my-preset"
        private const val COLLECTION_TAG = "my-tag"

        @JvmStatic
        @BeforeAll
        fun setUpDatabase() {
            Database.connect(SingleConnectionDataSource())
        }
    }

    @BeforeEach
    fun setUp() {
        resetDatabase()
        userRepo = UserRepository(kotlinx.coroutines.Dispatchers.IO)
        policy = SharedPoolVisibilityPolicy(userRepo, SHARED_OWNER_EMAIL)
        tester = runBlocking { testCaller(userRepo) }
        configRepo = ConfigRepository(Dispatchers.IO)
        collectionRepo = CollectionRepository(Dispatchers.IO)
        runRepo = PipelineRunRepository(Dispatchers.IO)
    }

    @Test
    fun `run reports the name of the preset its sections came from`() = testApplication {
        configureTestApp()
        val preset = configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val runId = startRun(configRepo.createRunConfig(runPresetSections(), PRESET_NAME, ownerId = tester.id))

        assertEquals(PRESET_NAME, presetNameOfRun(runId))
    }

    @Test
    fun `renaming the preset afterwards does not rename an already-started run's config`() = testApplication {
        configureTestApp()
        val preset = configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val runId = startRun(configRepo.createRunConfig(runPresetSections(), PRESET_NAME, ownerId = tester.id))

        val edited = testSavePresetRequest(name = "renamed-preset")
        configRepo.updatePresetFromRequest(preset.id, edited, OwnerScope.All)

        // The name was copied when the run was created, so renaming the preset leaves it alone.
        assertEquals(PRESET_NAME, presetNameOfRun(runId))
    }

    @Test
    fun `run reports the preset it came from even when its sections differ from it`() = testApplication {
        configureTestApp()
        val preset = configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val tweaked = runPresetSections().let { it.copy(main = it.main.copy(codeChangeCutoffMonths = 3)) }
        val runId = startRun(configRepo.createRunConfig(tweaked, PRESET_NAME, ownerId = tester.id))

        // The name records where the settings came from, not whether they were edited on the way.
        assertEquals(PRESET_NAME, presetNameOfRun(runId))
    }

    @Test
    fun `run started from a preset by name reports that preset`() = testApplication {
        configureTestApp()
        val preset = configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val runId = startRun(assertNotNull(configRepo.copyIntoRunConfig(preset.id, ownerId = tester.id)))

        assertEquals(PRESET_NAME, presetNameOfRun(runId))
    }

    @Test
    fun `run keeps reporting the preset name after the preset is deleted`() = testApplication {
        configureTestApp()
        val preset = configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        val runId = startRun(configRepo.createRunConfig(runPresetSections(), PRESET_NAME, ownerId = tester.id))
        configRepo.deletePreset(preset.id, OwnerScope.All)

        assertEquals(PRESET_NAME, presetNameOfRun(runId))
    }

    @Test
    fun `run listing reports the same config name as the single-run endpoint`() = testApplication {
        configureTestApp()
        val preset = configRepo.createPresetFromRequest(testSavePresetRequest(name = PRESET_NAME), ownerId = tester.id, ownerEmail = tester.email)
        startRun(configRepo.createRunConfig(runPresetSections(), PRESET_NAME, ownerId = tester.id))

        val listed = Json.parseToJsonElement(httpClient().get("/api/runs").bodyAsText()).jsonArray
        assertEquals(1, listed.size)
        assertEquals(PRESET_NAME, listed.single().jsonObject["parameters"]?.jsonObject?.get("presetName")?.jsonPrimitive?.content)
    }

    private fun runPresetSections() = testSearchPresetSections()

    private suspend fun startRun(runConfigId: String): String {
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        return runRepo.createNewRun(
            params = PipelineRunParameters(
                presetName = PRESET_NAME,
                searchParameters = SearchParameters(maxTasksToFind = 1),
                validationParameters = null,
            ),
            collectionId = collection.id,
            configId = runConfigId,
            runType = RunType.SEARCH,
            ownerId = tester.id,
        )
    }

    /** The `presetName` the run endpoint reports, read out of the raw response. */
    private suspend fun ApplicationTestBuilder.presetNameOfRun(runId: String): String? {
        val body = Json.parseToJsonElement(httpClient().get("/api/runs/$runId").bodyAsText()).jsonObject
        val parameters = assertNotNull(body["parameters"]).jsonObject
        return parameters["presetName"]?.jsonPrimitive?.contentOrNull
    }

    private fun ApplicationTestBuilder.configureTestApp() {
        application {
            configurePlugins()
            // Stamps every /api call with the test user's identity (no DB, auth disabled).
            configureAuth(
                enabled = false,
                devUserEmail = tester.email,
                verifier = TokenVerifier { null },
                resolveUser = { tester },
                resolveScope = { caller -> policy.scopeFor(caller) },
            )
            configureEndpoints(
                runService = PipelineRunService(runRepo, mockk(relaxed = true), mockk(relaxed = true)),
                orchestratorService = mockk(),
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
