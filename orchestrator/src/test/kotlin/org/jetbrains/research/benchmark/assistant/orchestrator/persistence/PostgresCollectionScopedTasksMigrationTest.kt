package org.jetbrains.research.benchmark.assistant.orchestrator.persistence

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.flywaydb.core.Flyway
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CloneMethod
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.CollectionRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.ExecutionValidationMemoryRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.PipelineRunRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.TaskInstanceRepository
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

/**
 * V21 lets one task be held by several collections and shares their accepted validations. Every
 * collection has to keep serving what it served before, so the data is written at V20 and read back
 * through the repositories once the database is current.
 */
@Tag("docker")
class PostgresCollectionScopedTasksMigrationTest {

    companion object {
        private val postgres = PostgreSQLContainer("postgres:18-alpine")
        private var databases = 0

        private const val ACCEPTED = "owner_repo-1"
        private const val REJECTED = "owner_repo-2"
        private const val UNTOUCHED = "owner_repo-3"
        private const val ACCEPTED_OUTSIDE_A_RUN = "owner_repo-4"
        private val STRATEGY = ValidationStrategy.SWE_BENCH

        @JvmStatic
        @BeforeAll
        fun startPostgres() {
            postgres.start()
        }

        @JvmStatic
        @AfterAll
        fun stopPostgres() {
            postgres.stop()
        }
    }

    private val taskRepo = TaskInstanceRepository(Dispatchers.IO)
    private val memoryRepo = ExecutionValidationMemoryRepository(Dispatchers.IO)
    private val collectionRepo = CollectionRepository(Dispatchers.IO)
    private val runRepo = PipelineRunRepository(Dispatchers.IO)

    @BeforeEach
    fun migrateLegacyDataset() {
        val dbUrl = createEmptyDatabase("collection_scoped_tasks_${databases++}")
        Flyway.configure().dataSource(dbUrl, postgres.username, postgres.password).target("20").load().migrate()
        runSql(dbUrl, LEGACY_DATASET)
        DatabaseFactory.init(dbUrl, postgres.username, SecretToken(postgres.password))
    }

    @Test
    fun `every task keeps its status, its results and its environment`(): Unit = runBlocking {
        val tasks = taskRepo.findByCollectionId("c1", OwnerScope.All, page = Page.UNBOUNDED).associateBy { it.instanceId }

        tasks.getValue(ACCEPTED).also {
            assertEquals(TaskStatus.SUCCESS, it.status)
            assertEquals(listOf(TestSuite("FailingTest")), it.failToPass)
            assertEquals(emptyList(), it.passToPass)
            assertEquals("FROM a", it.dockerFileContent)
            assertEquals("img-1", it.imageUrl)
        }
        tasks.getValue(REJECTED).also {
            assertEquals(TaskStatus.FAILED, it.status)
            assertEquals(2, it.attempt)
            assertNull(it.failToPass)
            assertNull(it.dockerFileContent)
        }
        tasks.getValue(UNTOUCHED).also {
            assertEquals(TaskStatus.PENDING, it.status)
            assertNull(it.failToPass)
        }
        tasks.getValue(ACCEPTED_OUTSIDE_A_RUN).also {
            assertEquals(TaskStatus.SUCCESS, it.status)
            assertEquals("FROM b", it.dockerFileContent)
        }
        assertEquals(4, tasks.size)
    }

    @Test
    fun `a validated task takes the strategy of the run whose batch validated it`(): Unit = runBlocking {
        val tasks = taskRepo.findByCollectionId("c1", OwnerScope.All, page = Page.UNBOUNDED).associateBy { it.instanceId }

        assertEquals(STRATEGY, tasks.getValue(ACCEPTED).validationStrategy)
        assertEquals(STRATEGY, tasks.getValue(REJECTED).validationStrategy)
        assertNull(tasks.getValue(UNTOUCHED).validationStrategy)
        assertNull(tasks.getValue(ACCEPTED_OUTSIDE_A_RUN).validationStrategy)
    }

    @Test
    fun `an accepted task of a known strategy is shared for reuse, and only that one`(): Unit = runBlocking {
        val shared = assertNotNull(memoryRepo.findValidatedTask(ACCEPTED, STRATEGY))

        assertEquals(listOf(TestSuite("FailingTest")), shared.tests.failToPass)
        assertEquals(Environment(dockerFileContent = "FROM a", imageUrl = "img-1"), shared.environment)
        assertNull(memoryRepo.findValidatedTask(ACCEPTED, ValidationStrategy.BUILDABLE_CHECK))
        assertNull(memoryRepo.findValidatedTask(REJECTED, STRATEGY))
        assertNull(memoryRepo.findValidatedTask(ACCEPTED_OUTSIDE_A_RUN, STRATEGY))
    }

    @Test
    fun `runs from before the setting reuse existing tasks`(): Unit = runBlocking {
        assertEquals(true, runRepo.findById("run", OwnerScope.All)?.parameters?.reuseExistingTasks)
    }

    @Test
    fun `a migrated task is collected into another collection and completed from its shared acceptance`(): Unit = runBlocking {
        val second = checkNotNull(collectionRepo.createIfTagFree(tag = "second-dataset", ownerId = "u1", ownerEmail = "owner@example.com")).id

        val added = taskRepo.saveAll(second, listOf(foundAgain(ACCEPTED)))
        val completed = taskRepo.completeFromValidatedTasks(taskRepo.findPendingIds(second, Int.MAX_VALUE), STRATEGY, CloneMethod.HTTP).completed

        assertEquals(1, added)
        assertEquals(1, completed.size)
        val inSecond = taskRepo.findByCollectionId(second, OwnerScope.All, page = Page.UNBOUNDED).single()
        assertEquals(TaskStatus.SUCCESS, inSecond.status)
        assertEquals("FROM a", inSecond.dockerFileContent)
        assertEquals(TaskStatus.SUCCESS, taskRepo.findByCollectionId("c1", OwnerScope.All, page = Page.UNBOUNDED)
            .single { it.instanceId == ACCEPTED }.status)
    }

    /** What a second search uploads for the same change: content only. */
    private fun foundAgain(instanceId: String) = TaskInstance(
        instanceId = instanceId,
        status = TaskStatus.PENDING,
        changeId = instanceId.substringAfterLast('-'),
        repo = "owner/repo",
        baseCommit = "base-sha",
        patch = "patch",
        problemStatement = "p",
        createdAt = Instant.parse("2024-01-01T00:00:00Z"),
        isCommit = false,
    )

    private fun createEmptyDatabase(name: String): String {
        runSql(postgres.jdbcUrl, "CREATE DATABASE $name")
        return postgres.jdbcUrl.replaceAfterLast('/', name)
    }

    private fun runSql(dbUrl: String, sql: String) {
        DriverManager.getConnection(dbUrl, postgres.username, postgres.password).use { connection ->
            connection.createStatement().use { it.execute(sql) }
        }
    }
}

/**
 * One dataset as V20 stored it: a task in every state the lifecycle and the memory could leave it in.
 * The validation run that batched tasks 1 and 2 used SWE_BENCH; tasks 3 and 4 were never batched.
 */
private val LEGACY_DATASET = """
    INSERT INTO users (id, email, created_at, updated_at) VALUES ('u1', 'owner@example.com', now(), now());
    INSERT INTO collections (id, tag, owner_id, created_at, updated_at) VALUES ('c1', 'legacy-dataset', 'u1', now(), now());
    INSERT INTO configs (id, "name", owner_id, created_at, updated_at, is_preset) VALUES ('cfg', 'run-config', 'u1', now(), now(), FALSE);
    INSERT INTO execution_validation_configs (config_id, clone_method, validation_strategy, image_saving_method, max_repair_attempts)
    VALUES ('cfg', 'SSH', 'SWE_BENCH', 'NONE', 3);
    INSERT INTO pipeline_runs (id, owner_id, run_type, collection_id, config_id, created_at, updated_at)
    VALUES ('run', 'u1', 'VALIDATION', 'c1', 'cfg', now(), now());
    INSERT INTO validation_batches (id, pipeline_run_id, batch_index, created_at, updated_at) VALUES ('batch', 'run', 0, now(), now());

    INSERT INTO repositories (repo) VALUES ('owner/repo');
    INSERT INTO commits (id, repo, sha) VALUES ('base', 'owner/repo', 'base-sha');
    INSERT INTO pull_requests (id, repo, "number", url)
    VALUES ('pr1', 'owner/repo', 1, ''), ('pr2', 'owner/repo', 2, ''), ('pr3', 'owner/repo', 3, ''),
           ('pr4', 'owner/repo', 4, '');

    INSERT INTO task_instances (id, task_instance_id, collection_id, batch_id, repo, pull_request_id, status, attempt,
                                change_id, is_commit, base_commit_id, code_patch, problem_statement,
                                fail_to_pass_test_suites, pass_to_pass_test_suites, code_change_created_at, created_at,
                                updated_at)
    VALUES ('r1', 'owner_repo-1', 'c1', 'batch', 'owner/repo', 'pr1', 'SUCCESS', 0, '1', FALSE, 'base', 'patch', 'p',
            '[{"name":"FailingTest"}]', '[]', now(), now(), now()),
           ('r2', 'owner_repo-2', 'c1', 'batch', 'owner/repo', 'pr2', 'FAILED', 2, '2', FALSE, 'base', 'patch', 'p',
            NULL, NULL, now(), now(), now()),
           ('r3', 'owner_repo-3', 'c1', NULL, 'owner/repo', 'pr3', 'PENDING', 0, '3', FALSE, 'base', 'patch', 'p',
            NULL, NULL, now(), now(), now()),
           ('r4', 'owner_repo-4', 'c1', NULL, 'owner/repo', 'pr4', 'SUCCESS', 0, '4', FALSE, 'base', 'patch', 'p',
            '[{"name":"OtherTest"}]', '[]', now(), now(), now());

    INSERT INTO environment (task_instance_id, dockerfile_content, image_url)
    VALUES ('owner_repo-1', 'FROM a', 'img-1'), ('owner_repo-4', 'FROM b', NULL);

    INSERT INTO execution_validation_memory (task_instance_id, status, "comment", created_at, updated_at)
    VALUES ('owner_repo-1', 'ACCEPTED', NULL, now(), now()),
           ('owner_repo-2', 'REJECTED', 'no tests', now(), now());
""".trimIndent()
