package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.ProjectSetupCommands
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyAcceptedOutcome
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class FileSystemExecutionValidationMemoryStorageTest {

    companion object {
        private const val OWNER = "test-owner"
        private const val REPO = "test-repo"
        private const val OTHER_REPO = "test-repo-other"
        private const val TASK_INSTANCE_ID = "test-owner_test-repo-1"
        private const val OTHER_TASK_INSTANCE_ID = "test-owner_test-repo-2"
        private val STRATEGY = ValidationStrategy.SWE_BENCH
        private val OTHER_STRATEGY = ValidationStrategy.BUILDABLE_CHECK
    }

    @Test
    fun `returns null when nothing remembered for the task`(@TempDir tempDir: Path) = runTest {
        val storage = FileSystemExecutionValidationMemoryStorage(tempDir)

        assertNull(storage.getStatus(TASK_INSTANCE_ID, STRATEGY))
    }

    @Test
    fun `Accepted save round-trips through getStatus with its results`(@TempDir tempDir: Path) = runTest {
        val storage = FileSystemExecutionValidationMemoryStorage(tempDir)
        val accepted = dummyAcceptedOutcome(TASK_INSTANCE_ID, STRATEGY)

        storage.saveStatus(accepted)

        assertEquals(accepted, storage.getStatus(TASK_INSTANCE_ID, STRATEGY))
    }

    @Test
    fun `a rejection is not remembered`(@TempDir tempDir: Path) = runTest {
        val storage = FileSystemExecutionValidationMemoryStorage(tempDir)

        storage.saveStatus(rejected("patch does not apply"))

        assertNull(storage.getStatus(TASK_INSTANCE_ID, STRATEGY))
    }

    @Test
    fun `a remembered success is kept over a later failure`(@TempDir tempDir: Path) = runTest {
        val storage = FileSystemExecutionValidationMemoryStorage(tempDir)
        storage.saveStatus(dummyAcceptedOutcome(TASK_INSTANCE_ID, STRATEGY))

        storage.saveStatus(rejected("a later attempt failed"))

        assertIs<ExecutionValidationMemoryStatus.Accepted>(storage.getStatus(TASK_INSTANCE_ID, STRATEGY))
    }

    @Test
    fun `a later success replaces an earlier one`(@TempDir tempDir: Path) = runTest {
        val storage = FileSystemExecutionValidationMemoryStorage(tempDir)
        storage.saveStatus(dummyAcceptedOutcome(TASK_INSTANCE_ID, STRATEGY, environment = Environment("FROM first")))
        val later = dummyAcceptedOutcome(TASK_INSTANCE_ID, STRATEGY, environment = Environment("FROM second"))

        storage.saveStatus(later)

        assertEquals(later, storage.getStatus(TASK_INSTANCE_ID, STRATEGY))
    }

    @Test
    fun `outcomes are isolated per taskInstanceId`(@TempDir tempDir: Path) = runTest {
        val storage = FileSystemExecutionValidationMemoryStorage(tempDir)
        val accepted = dummyAcceptedOutcome(TASK_INSTANCE_ID, STRATEGY)
        storage.saveStatus(accepted)
        storage.saveStatus(dummyAcceptedOutcome(OTHER_TASK_INSTANCE_ID, STRATEGY))

        assertEquals(accepted, storage.getStatus(TASK_INSTANCE_ID, STRATEGY))
        assertIs<ExecutionValidationMemoryStatus.Accepted>(storage.getStatus(OTHER_TASK_INSTANCE_ID, STRATEGY))
    }

    @Test
    fun `a rejection left by an earlier run is not read back`(@TempDir tempDir: Path) = runTest {
        val storage = FileSystemExecutionValidationMemoryStorage(tempDir)
        val file = tempDir.resolve("status").resolve(TASK_INSTANCE_ID).resolve("${STRATEGY.name}.json")
        Files.createDirectories(file.parent)
        Files.writeString(file, Json.encodeToString(ExecutionValidationMemoryStatus.serializer(), rejected("left by an earlier run")))

        assertNull(storage.getStatus(TASK_INSTANCE_ID, STRATEGY))
    }

    @Test
    fun `outcomes are isolated per validation strategy`(@TempDir tempDir: Path) = runTest {
        val storage = FileSystemExecutionValidationMemoryStorage(tempDir)
        storage.saveStatus(dummyAcceptedOutcome(TASK_INSTANCE_ID, OTHER_STRATEGY))

        assertNull(storage.getStatus(TASK_INSTANCE_ID, STRATEGY))
        assertIs<ExecutionValidationMemoryStatus.Accepted>(storage.getStatus(TASK_INSTANCE_ID, OTHER_STRATEGY))
    }

    @Test
    fun `returns null when no setup commands remembered for the repo`(@TempDir tempDir: Path) = runTest {
        val storage = FileSystemExecutionValidationMemoryStorage(tempDir)

        assertNull(storage.getProjectSetupCommands(OWNER, REPO))
    }

    @Test
    fun `setup commands save round-trips through getProjectSetupCommands`(@TempDir tempDir: Path) = runTest {
        val storage = FileSystemExecutionValidationMemoryStorage(tempDir)
        val commands = mapOf("" to listOf("mvn test", "mvn clean"), "core" to listOf("./gradlew :core:test"))

        storage.saveProjectSetupCommands(ProjectSetupCommands(OWNER, REPO, commands))

        assertEquals(commands, storage.getProjectSetupCommands(OWNER, REPO))
    }

    @Test
    fun `setup commands save overwrites previous commands for the same repo`(@TempDir tempDir: Path) = runTest {
        val storage = FileSystemExecutionValidationMemoryStorage(tempDir)
        storage.saveProjectSetupCommands(ProjectSetupCommands(OWNER, REPO, mapOf("" to listOf("first"))))
        storage.saveProjectSetupCommands(ProjectSetupCommands(OWNER, REPO, mapOf("module-b" to listOf("b-test"))))

        assertEquals(mapOf("module-b" to listOf("b-test")), storage.getProjectSetupCommands(OWNER, REPO))
    }

    @Test
    fun `setup commands are isolated per repo`(@TempDir tempDir: Path) = runTest {
        val storage = FileSystemExecutionValidationMemoryStorage(tempDir)
        storage.saveProjectSetupCommands(ProjectSetupCommands(OWNER, REPO, mapOf("" to listOf("a"))))
        storage.saveProjectSetupCommands(ProjectSetupCommands(OWNER, OTHER_REPO, mapOf("" to listOf("b"))))

        assertEquals(mapOf("" to listOf("a")), storage.getProjectSetupCommands(OWNER, REPO))
        assertEquals(mapOf("" to listOf("b")), storage.getProjectSetupCommands(OWNER, OTHER_REPO))
    }

    private fun rejected(comment: String) = ExecutionValidationMemoryStatus.Rejected(TASK_INSTANCE_ID, STRATEGY, comment)
}
