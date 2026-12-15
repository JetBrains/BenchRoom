package org.jetbrains.research.benchmark.assistant.orchestrator.persistence

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.testCacheHousekeepingConfig
import org.jetbrains.research.benchmark.assistant.orchestrator.createPresetFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.ConfigRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.UserRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.repositoryInImageDockerConfig
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.testcontainers.postgresql.PostgreSQLContainer
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

@Tag("docker")
class PostgresSchemaTest {

    companion object {
        // Same image as the local integration environment.
        private val postgres = PostgreSQLContainer("postgres:18-alpine")
        private val baselineMigration = PostgresSchemaTest::class.java
            .getResource("/db/migration/B15__baseline.sql")!!.readText()
        // Flyway's default naming: a versioned (V) or baseline (B) prefix, the version, then `__`.
        private val migrationFileName = Regex("""([VB])(\d+(?:[._]\d+)*)__.+\.sql""")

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

    @Test
    fun `an empty database is migrated to match the Exposed table definitions`() {
        val dbUrl = createEmptyDatabase("empty")

        initDatabase(dbUrl)

        assertEquals(migrationsInDirectory(baselineType = "SQL_BASELINE"), appliedMigrations(dbUrl))
        assertEquals(emptyList(), DatabaseFactory.pendingSchemaChanges())
    }

    @Test
    fun `a database that predates Flyway is baselined instead of migrated`() {
        val dbUrl = createEmptyDatabase("pre_flyway")
        runSql(dbUrl, baselineMigration)

        initDatabase(dbUrl)

        assertEquals(migrationsInDirectory(baselineType = "BASELINE"), appliedMigrations(dbUrl))
        assertEquals(emptyList(), DatabaseFactory.pendingSchemaChanges())
    }

    @Test
    fun `a database at V16 keeps its pipeline runs when V17 drops max_parallel_execution_validation`() {
        val dbUrl = createEmptyDatabase("at_v16")
        flyway(dbUrl).target(MigrationVersion.fromVersion("16")).load().migrate()
        runSql(
            dbUrl,
            """
            INSERT INTO users (id, email, created_at, updated_at) VALUES ('u', 'u@example.com', now(), now());
            INSERT INTO configs (id, "name", owner_id, created_at, updated_at, is_preset) VALUES ('c', 'config', 'u', now(), now(), FALSE);
            INSERT INTO collections (id, tag, owner_id, created_at, updated_at) VALUES ('col', 'tag', 'u', now(), now());
            INSERT INTO pipeline_runs (id, owner_id, run_type, max_parallel_execution_validation, collection_id, config_id, created_at, updated_at)
                VALUES ('run', 'u', 'VALIDATION', 1, 'col', 'c', now(), now());
            """,
        )

        initDatabase(dbUrl)

        assertEquals(listOf("run"), queryStrings(dbUrl, "SELECT id FROM pipeline_runs"))
        assertEquals(
            emptyList(),
            queryStrings(dbUrl, "SELECT column_name FROM information_schema.columns WHERE table_name = 'pipeline_runs' AND column_name = 'max_parallel_execution_validation'"),
        )
        assertEquals(emptyList(), DatabaseFactory.pendingSchemaChanges())
    }

    @Test
    fun `a search run that predates V22 reads as not tracking its found tasks`() {
        val dbUrl = createEmptyDatabase("at_v21")
        flyway(dbUrl).target(MigrationVersion.fromVersion("21")).load().migrate()
        runSql(
            dbUrl,
            """
            INSERT INTO users (id, email, created_at, updated_at) VALUES ('u', 'u@example.com', now(), now());
            INSERT INTO configs (id, "name", owner_id, created_at, updated_at, is_preset) VALUES ('c', 'config', 'u', now(), now(), FALSE);
            INSERT INTO collections (id, tag, owner_id, created_at, updated_at) VALUES ('col', 'tag', 'u', now(), now());
            INSERT INTO pipeline_runs (id, owner_id, run_type, collection_id, config_id, created_at, updated_at)
                VALUES ('run', 'u', 'SEARCH', 'col', 'c', now(), now());
            """,
        )

        initDatabase(dbUrl)

        assertEquals(listOf("f"), queryStrings(dbUrl, "SELECT tracks_found_tasks FROM pipeline_runs WHERE id = 'run'"))
        assertEquals(emptyList(), DatabaseFactory.pendingSchemaChanges())
    }


    @Test
    fun `V27 gives each shared acceptance the report of a dataset task it was accepted from`() {
        val dbUrl = createEmptyDatabase("acceptance_reports")
        flyway(dbUrl).target(MigrationVersion.fromVersion("26")).load().migrate()
        runSql(
            dbUrl,
            """
            INSERT INTO users (id, email, created_at, updated_at) VALUES ('u', 'u@example.com', now(), now());
            INSERT INTO collections (id, tag, owner_id, created_at, updated_at) VALUES ('c', 'dataset', 'u', now(), now());
            INSERT INTO repositories (repo) VALUES ('owner/repo');
            INSERT INTO commits (id, repo, sha) VALUES ('base', 'owner/repo', 'base-sha');
            INSERT INTO pull_requests (id, repo, "number", url) VALUES ('pr1', 'owner/repo', 1, ''), ('pr2', 'owner/repo', 2, '');
            INSERT INTO task_instances (id, task_instance_id, collection_id, repo, pull_request_id, status, attempt, change_id,
                                        is_commit, base_commit_id, code_patch, problem_statement, validation_strategy,
                                        execution_validation_report, code_change_created_at, created_at, updated_at)
            VALUES ('r1', 'owner_repo-1', 'c', 'owner/repo', 'pr1', 'SUCCESS', 0, '1', FALSE, 'base', 'patch', 'p', 'SWE_BENCH',
                    '{"baseImage":{"isDockerInDocker":true}}', now(), now(), now()),
                   ('r2', 'owner_repo-2', 'c', 'owner/repo', 'pr2', 'FAILED', 0, '2', FALSE, 'base', 'patch', 'p', 'SWE_BENCH',
                    '{"baseImage":{"isDockerInDocker":false}}', now(), now(), now());
            INSERT INTO validated_tasks (task_instance_id, validation_strategy, fail_to_pass_test_suites, pass_to_pass_test_suites,
                                         dockerfile_content, created_at, updated_at)
            VALUES ('owner_repo-1', 'SWE_BENCH', '[]', '[]', 'FROM a', now(), now()),
                   ('owner_repo-2', 'SWE_BENCH', '[]', '[]', 'FROM b', now(), now());
            """,
        )

        flyway(dbUrl).target(MigrationVersion.fromVersion("27")).load().migrate()

        assertEquals(
            listOf("owner_repo-1|{\"baseImage\": {\"isDockerInDocker\": true}}", "owner_repo-2|null"),
            queryStrings(
                dbUrl,
                "SELECT concat_ws('|', task_instance_id, coalesce(execution_validation_report::text, 'null')) FROM validated_tasks ORDER BY task_instance_id",
            ),
            "Only a task its dataset holds as accepted gives its report",
        )
    }

    @Test
    fun `V28 splits each shared acceptance's report into its parts, and keeps none from a report that lacks one`() {
        val dbUrl = createEmptyDatabase("acceptance_report_parts")
        flyway(dbUrl).target(MigrationVersion.fromVersion("27")).load().migrate()
        runSql(
            dbUrl,
            """
            INSERT INTO validated_tasks (task_instance_id, validation_strategy, fail_to_pass_test_suites, pass_to_pass_test_suites,
                                         dockerfile_content, execution_validation_report, created_at, updated_at)
            VALUES ('owner_repo-1', 'SWE_BENCH', '[]', '[]', 'FROM a',
                    '{"failToPass":[],"passToPass":[],"actions":[{"type":"StartDockerDaemon"}],"baseImage":{"isDockerInDocker":true},"setupCommands":{"build":["mvn compile"]}}',
                    now(), now()),
                   ('owner_repo-2', 'SWE_BENCH', '[]', '[]', 'FROM b', '{"baseImage":{"isDockerInDocker":false}}', now(), now()),
                   ('owner_repo-3', 'SWE_BENCH', '[]', '[]', 'FROM c', NULL, now(), now());
            """,
        )

        initDatabase(dbUrl)

        assertEquals(
            listOf(
                "owner_repo-1|[{\"type\": \"StartDockerDaemon\"}]|{\"isDockerInDocker\": true}|{\"build\": [\"mvn compile\"]}",
                "owner_repo-2|null|null|null",
                "owner_repo-3|null|null|null",
            ),
            queryStrings(
                dbUrl,
                "SELECT concat_ws('|', task_instance_id, coalesce(actions::text, 'null'), coalesce(base_image::text, 'null'), " +
                    "coalesce(setup_commands::text, 'null')) FROM validated_tasks ORDER BY task_instance_id",
            ),
        )
    }

    @Test
    fun `presets and run configs saved before V29 read back as they were, with the new fields at their defaults`() = runBlocking {
        val dbUrl = createEmptyDatabase("at_v28")
        flyway(dbUrl).target(MigrationVersion.fromVersion("28")).load().migrate()
        runSql(
            dbUrl,
            """
            INSERT INTO users (id, email, created_at, updated_at) VALUES ('u', 'u@example.com', now(), now());
            INSERT INTO configs (id, "name", owner_id, created_at, updated_at, is_preset) VALUES ('preset', 'preset', 'u', now(), now(), TRUE);
            INSERT INTO configs (id, "name", owner_id, created_at, updated_at, is_preset) VALUES ('snapshot', 'preset', 'u', now(), now(), FALSE);
            ${validationSectionsAtV28("preset")}
            ${validationSectionsAtV28("snapshot")}
            INSERT INTO task_generation_configs (config_id, fetch_version) VALUES ('preset', FALSE);
            ${searchFilters("preset")}
            INSERT INTO collections (id, tag, owner_id, created_at, updated_at) VALUES ('col', 'tag', 'u', now(), now());
            INSERT INTO pipeline_runs (id, owner_id, run_type, collection_id, config_id, created_at, updated_at)
                VALUES ('run', 'u', 'VALIDATION', 'col', 'snapshot', now(), now());
            """,
        )

        initDatabase(dbUrl)

        val configRepo = ConfigRepository(dispatcher = Dispatchers.IO)
        // V29–V33 left a mount BIND, no passthrough names or git credentials, housekeeping off, the standard agents and the
        // default execution timeout
        val docker = DockerConfig(
            image = DockerImageConfig("docker/jvm/", "benchmark-agent-env-jvm", agentExplanation = "Java is installed.", buildPlatform = null),
            mounts = listOf(MountConfig("build/cache", "/root/.cache", createIfNotExists = true)),
            postCloneScript = null,
            isDockerInDocker = false,
        )
        val executionValidation = ExecutionValidationConfig(
            cloneMethod = CloneMethod.SSH,
            imageSaver = ImageSavingConfig(
                method = ImageSavingMethod.NONE,
                registryConfig = DockerRegistryConfig("test.registry.com", "test.registry.com/repo", DockerRegistryCredentialType.GAR),
                tag = "latest",
            ),
            maxRepairAttempts = 3,
        )
        val preset = assertNotNull(configRepo.findPresetById("preset", OwnerScope.All))
        assertEquals(docker, preset.docker)
        assertEquals(executionValidation, preset.executionValidation)
        val runConfig = assertIs<ValidationRunConfig>(configRepo.findByPipelineRunId("run", OwnerScope.All))
        assertEquals(docker, runConfig.docker)
        assertEquals(executionValidation, runConfig.executionValidation)
    }

    /** V29–V33 did not change how filters are stored, so these are the rows the current code writes. */
    private fun searchFilters(configId: String): String {
        val request = testSavePresetRequest()
        val filters = SearchFilterSerializer.toNamedFilters(request.commitSearch, "commit_search") +
            SearchFilterSerializer.toNamedFilters(request.prSearch, "pr_search") +
            SearchFilterSerializer.toNamedFilters(request.repoSearch, "repo_search")
        return filters.entries.joinToString("\n") { (name, json) ->
            "INSERT INTO config_filters (id, config_id, filter_name, parameters_json) " +
                "VALUES ('$configId.$name', '$configId', '$name', '${json.replace("'", "''")}');"
        }
    }

    /** The sections a validation run needs, with only the columns they had at V28. */
    private fun validationSectionsAtV28(configId: String) = """
        INSERT INTO main_configs (config_id, vcs, issue_system, code_change_type, code_change_cutoff_months)
            VALUES ('$configId', 'GITHUB', 'GITHUB', 'PR', 24);
        INSERT INTO docker_configs (config_id, dockerfile_directory, docker_image_tag, agent_explanation, build_platform, post_clone_script, is_docker_in_docker)
            VALUES ('$configId', 'docker/jvm/', 'benchmark-agent-env-jvm', 'Java is installed.', NULL, NULL, FALSE);
        INSERT INTO docker_mounts (config_id, machine_path, container_path, create_if_not_exists)
            VALUES ('$configId', 'build/cache', '/root/.cache', TRUE);
        INSERT INTO execution_validation_configs
            (config_id, clone_method, validation_strategy, image_saving_method, registry_address, repository_address, credentials, image_tag, max_repair_attempts)
            VALUES ('$configId', 'SSH', 'SWE_BENCH', 'NONE', 'test.registry.com', 'test.registry.com/repo', 'GAR', 'latest', 3);
    """


    @Test
    fun `the docker fields of an image that contains the repository round-trip, copy and delete`() = runBlocking {
        val dbUrl = createEmptyDatabase("docker_fields")
        initDatabase(dbUrl)
        val user = UserRepository(Dispatchers.IO).findOrCreate("tester@example.com")
        val configRepo = ConfigRepository(dispatcher = Dispatchers.IO)
        val docker = repositoryInImageDockerConfig()

        val preset = configRepo.createPresetFromRequest(
            testSavePresetRequest(name = "in-image").copy(docker = docker), ownerId = user.id, ownerEmail = user.email,
        )
        val stored = assertNotNull(configRepo.findPresetById(preset.id, OwnerScope.All)).docker
        // Without ORDER BY PostgreSQL may return the mounts in any order.
        assertEquals(docker, stored.copy(mounts = stored.mounts.sortedBy { it.machinePath }))

        val snapshotId = assertNotNull(configRepo.copyIntoRunConfig(preset.id, ownerId = user.id))
        // Unlike the SQLite test database, PostgreSQL enforces the foreign keys: the delete fails while any
        // section row of the preset (docker_env_passthrough included) is left.
        assertTrue(configRepo.deletePreset(preset.id, OwnerScope.All))
        assertEquals(emptyList(), passthroughNames(dbUrl, preset.id))
        assertEquals(listOf("EXAMPLE_CLIENT_ID", "EXAMPLE_CLIENT_SECRET"), passthroughNames(dbUrl, snapshotId))
    }

    @Test
    fun `cache housekeeping round-trips through its JSONB column`() = runBlocking {
        val dbUrl = createEmptyDatabase("cache_housekeeping")
        initDatabase(dbUrl)
        val user = UserRepository(Dispatchers.IO).findOrCreate("tester@example.com")
        val configRepo = ConfigRepository(dispatcher = Dispatchers.IO)
        val executionValidation = testCacheHousekeepingConfig()

        val preset = configRepo.createPresetFromRequest(
            testSavePresetRequest(name = "cache-housekeeping").copy(executionValidation = executionValidation), ownerId = user.id, ownerEmail = user.email,
        )

        assertEquals(executionValidation, assertNotNull(configRepo.findPresetById(preset.id, OwnerScope.All)).executionValidation)
    }

    private fun passthroughNames(dbUrl: String, configId: String): List<String> =
        DriverManager.getConnection(dbUrl, postgres.username, postgres.password).use { connection ->
            connection.prepareStatement("SELECT name FROM docker_env_passthrough WHERE config_id = ? ORDER BY name").use { statement ->
                statement.setString(1, configId)
                statement.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.getString("name")) } }
            }
        }

    /**
     * The history every file in `db/migration` leaves once applied, in order: the baseline file's
     * row as [baselineType], then an `SQL` row per versioned migration. Flyway silently skips a
     * `.sql` file it cannot parse as a migration, so such a file fails here instead.
     */
    private fun migrationsInDirectory(baselineType: String): List<Pair<String, String>> {
        val directory = Path.of(PostgresSchemaTest::class.java.getResource("/db/migration")!!.toURI())
        return directory.listDirectoryEntries("*.sql")
            .map { file ->
                val (prefix, version) = migrationFileName.matchEntire(file.name)?.destructured
                    ?: fail("db/migration/${file.name} is not named like a migration: V<version>__<description>.sql")
                MigrationVersion.fromVersion(version) to if (prefix == "B") baselineType else "SQL"
            }
            .sortedBy { (version, _) -> version }
            .map { (version, type) -> version.version to type }
    }


    private fun createEmptyDatabase(name: String): String {
        runSql(postgres.jdbcUrl, "CREATE DATABASE $name")
        return postgres.jdbcUrl.replaceAfterLast('/', name)
    }

    /** Flyway as [DatabaseFactory] configures it for an empty database. */
    private fun flyway(dbUrl: String) =
        Flyway.configure().dataSource(dbUrl, postgres.username, postgres.password)

    private fun initDatabase(dbUrl: String) =
        DatabaseFactory.init(dbUrl, postgres.username, SecretToken(postgres.password))

    private fun runSql(dbUrl: String, sql: String) {
        DriverManager.getConnection(dbUrl, postgres.username, postgres.password).use { connection ->
            connection.createStatement().use { it.execute(sql) }
        }
    }

    private fun queryStrings(dbUrl: String, sql: String): List<String> =
        DriverManager.getConnection(dbUrl, postgres.username, postgres.password).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(sql).use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
            }
        }

    private fun appliedMigrations(dbUrl: String): List<Pair<String, String>> =
        DriverManager.getConnection(dbUrl, postgres.username, postgres.password).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(
                    "SELECT version, type FROM flyway_schema_history WHERE success ORDER BY installed_rank"
                ).use { rows ->
                    buildList { while (rows.next()) add(rows.getString("version") to rows.getString("type")) }
                }
            }
        }
}
