package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RunType
import org.jetbrains.research.benchmark.assistant.orchestrator.testCollection
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.common.model.domain.PipelineRunParameters
import org.jetbrains.research.benchmark.assistant.common.model.domain.SearchParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.createPresetFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.testCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PipelineRunRepositoryTest {

    private lateinit var runRepo: PipelineRunRepository
    private lateinit var configRepo: ConfigRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var userRepo: UserRepository
    private lateinit var tester: CallerIdentity.User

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
        runRepo = PipelineRunRepository(dispatcher = Dispatchers.IO)
        configRepo = ConfigRepository(dispatcher = Dispatchers.IO)
        collectionRepo = CollectionRepository(dispatcher = Dispatchers.IO)
        userRepo = UserRepository(dispatcher = Dispatchers.IO)
        tester = runBlocking { testCaller(userRepo) }
    }

    @Test
    fun `a new search run tracks the tasks it finds`() = runTest {
        assertTrue(assertNotNull(run(createRun())).tracksFoundTasks)
    }

    @Test
    fun `a validation run does not track found tasks`() = runTest {
        assertFalse(assertNotNull(run(createRun(RunType.VALIDATION))).tracksFoundTasks)
    }

    private suspend fun run(runId: String) = runRepo.findById(runId, OwnerScope.All)

    private suspend fun createRun(runType: RunType = RunType.SEARCH): String {
        val preset = configRepo.createPresetFromRequest(
            testSavePresetRequest(name = PRESET_NAME),
            ownerId = tester.id,
            ownerEmail = tester.email,
        )
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        return runRepo.createNewRun(
            params = PipelineRunParameters(
                presetName = PRESET_NAME,
                searchParameters = SearchParameters(maxTasksToFind = 10),
                validationParameters = null,
            ),
            collectionId = collection.id,
            configId = preset.id,
            runType = runType,
            ownerId = tester.id,
        )
    }
}
