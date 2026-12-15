package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.PostCloneScript
import org.jetbrains.research.benchmark.assistant.common.model.domain.ProjectSetupCommands
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.ValidatedTasksTable
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.shareAcceptance
import org.jetbrains.research.benchmark.assistant.orchestrator.testAcceptedOutcome
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExecutionValidationMemoryRepositoryTest {

    private lateinit var repository: ExecutionValidationMemoryRepository

    companion object {
        private const val OWNER = "detekt"
        private const val REPO = "detekt"
        private const val OTHER_REPO = "detekt-compiler-plugin"
        private const val TASK_INSTANCE_ID = "detekt_detekt-9013"
        private const val OTHER_TASK_INSTANCE_ID = "detekt_detekt-9100"
        private val STRATEGY = ValidationStrategy.SWE_BENCH
        private val OTHER_STRATEGY = ValidationStrategy.BUILDABLE_CHECK

        @JvmStatic
        @BeforeAll
        fun setUpDatabase() {
            Database.connect(SingleConnectionDataSource())
        }
    }

    @BeforeEach
    fun setUp() {
        resetDatabase()
        repository = ExecutionValidationMemoryRepository(dispatcher = Dispatchers.IO)
    }

    @Test
    fun `findValidatedTask returns null when the task was never accepted`() = runTest {
        assertNull(repository.findValidatedTask(TASK_INSTANCE_ID, STRATEGY))
    }

    @Test
    fun `a validated task round-trips with its results`() = runTest {
        val accepted = testAcceptedOutcome(
            taskInstanceId = TASK_INSTANCE_ID,
            validationStrategy = STRATEGY,
            passToPass = listOf(TestSuite("PassingTest", executionCommand = "mvn test -Dtest=PassingTest")),
            environment = Environment(
                dockerFileContent = "FROM ubuntu:22.04",
                imageUrl = "registry/detekt_detekt-9013",
                postCloneScript = PostCloneScript(name = "setup.sh", content = "echo setup"),
            ),
        )
        shareAcceptance(accepted)

        assertEquals(accepted, repository.findValidatedTask(TASK_INSTANCE_ID, STRATEGY))
    }

    @Test
    fun `a later acceptance replaces an earlier one`() = runTest {
        shareAcceptance(testAcceptedOutcome(TASK_INSTANCE_ID, STRATEGY, environment = Environment("FROM first")))
        val later = testAcceptedOutcome(TASK_INSTANCE_ID, STRATEGY, environment = Environment("FROM later"))

        shareAcceptance(later)

        assertEquals(later, repository.findValidatedTask(TASK_INSTANCE_ID, STRATEGY))
        assertEquals(1L, transaction { ValidatedTasksTable.selectAll().count() })
    }

    @Test
    fun `a task keeps one validated copy per strategy`() = runTest {
        val swebench = testAcceptedOutcome(TASK_INSTANCE_ID, STRATEGY, environment = Environment("FROM a"))
        val buildable = testAcceptedOutcome(TASK_INSTANCE_ID, OTHER_STRATEGY, environment = Environment("FROM b"))

        shareAcceptance(swebench)
        shareAcceptance(buildable)

        assertEquals(swebench, repository.findValidatedTask(TASK_INSTANCE_ID, STRATEGY))
        assertEquals(buildable, repository.findValidatedTask(TASK_INSTANCE_ID, OTHER_STRATEGY))
    }

    @Test
    fun `validated tasks are isolated per taskInstanceId`() = runTest {
        shareAcceptance(testAcceptedOutcome(TASK_INSTANCE_ID, STRATEGY))

        assertNull(repository.findValidatedTask(OTHER_TASK_INSTANCE_ID, STRATEGY))
    }

    @Test
    fun `getProjectSetupCommands returns null when nothing remembered`() = runTest {
        assertNull(repository.getProjectSetupCommands(OWNER, REPO))
    }

    @Test
    fun `setup commands save round-trips through getProjectSetupCommands`() = runTest {
        val commands = mapOf("" to listOf("./gradlew build"), "core" to listOf("./gradlew :core:test"))
        repository.saveProjectSetupCommands(ProjectSetupCommands(OWNER, REPO, commands))

        assertEquals(commands, repository.getProjectSetupCommands(OWNER, REPO))
    }

    @Test
    fun `setup commands save overwrites previous commands for the same repo`() = runTest {
        repository.saveProjectSetupCommands(ProjectSetupCommands(OWNER, REPO, mapOf("" to listOf("first"))))
        repository.saveProjectSetupCommands(ProjectSetupCommands(OWNER, REPO, mapOf("module-b" to listOf("b-test"))))

        assertEquals(mapOf("module-b" to listOf("b-test")), repository.getProjectSetupCommands(OWNER, REPO))
    }

    @Test
    fun `setup commands are isolated per repo`() = runTest {
        repository.saveProjectSetupCommands(ProjectSetupCommands(OWNER, REPO, mapOf("" to listOf("a"))))
        repository.saveProjectSetupCommands(ProjectSetupCommands(OWNER, OTHER_REPO, mapOf("" to listOf("b"))))

        assertEquals(mapOf("" to listOf("a")), repository.getProjectSetupCommands(OWNER, REPO))
        assertEquals(mapOf("" to listOf("b")), repository.getProjectSetupCommands(OWNER, OTHER_REPO))
    }
}
