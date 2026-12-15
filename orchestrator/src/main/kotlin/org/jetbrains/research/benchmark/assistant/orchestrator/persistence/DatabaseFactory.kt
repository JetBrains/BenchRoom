package org.jetbrains.research.benchmark.assistant.orchestrator.persistence

import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.migration.jdbc.MigrationUtils
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.*
import org.slf4j.LoggerFactory

/** In creation order: every table comes after the tables it references. */
val orchestratorTables: Array<Table> = arrayOf(
    // Users own configs/collections/runs, so the table must exist first
    UsersTable,
    // Configuration tables (must be created before collections which references configs)
    ConfigsTable,
    MainConfigsTable,
    ConfigFiltersTable,
    DockerConfigsTable,
    DockerMountsTable,
    DockerEnvPassthroughTable,
    DockerGitCredentialsTable,
    ExecutionValidationConfigsTable,
    TaskGenerationConfigsTable,
    // Collections reference configs
    CollectionsTable,
    // Pipeline runs reference collections
    PipelineRunsTable,
    // Validation batches reference pipeline runs
    ValidationBatchesTable,
    // Builds reference pipeline runs and validation batches
    BuildsTable,
    // Repositories, commits, pull requests
    RepositoriesTable,
    CommitsTable,
    PullRequestsTable,
    // Task instances reference collections, builds, batches, commits, pull requests
    TaskInstancesTable,
    IssuesTable,
    // Execution validation memory
    ValidatedTasksTable,
    ProjectSetupCommandsTable,
)

/**
 * Connects to the database picked by the JDBC URL and brings its schema up to date.
 *
 * PostgreSQL databases are migrated by Flyway from `src/main/resources/db/migration`; Exposed
 * never changes their schema. SQLite is a throwaway local-development database whose tables
 * Exposed creates instead, because the migrations are PostgreSQL SQL.
 */
object DatabaseFactory {

    private val logger = LoggerFactory.getLogger(DatabaseFactory::class.java)

    private const val SQLITE_INTERNAL_INDEX_PREFIX = "sqlite_autoindex_"

    /** Version assigned to an existing schema that has no Flyway history. */
    private const val PRE_FLYWAY_SCHEMA_VERSION = "15"

    private enum class Dialect(val driverClassName: String) {
        POSTGRESQL("org.postgresql.Driver"),
        SQLITE("org.sqlite.JDBC"),
    }

    fun init(dbUrl: String, dbUser: String, dbPassword: SecretToken) {
        logger.info("Initializing database at: $dbUrl")
        val dialect = dialectOf(dbUrl)

        // SQLite typically ignores username/password, but passing them doesn't hurt.
        // For PostgreSQL they are required.
        Database.connect(
            url = dbUrl,
            driver = dialect.driverClassName,
            user = dbUser,
            password = dbPassword.reveal(),
        )

        when (dialect) {
            Dialect.POSTGRESQL -> {
                logger.info("Migrating database at: $dbUrl")
                migrate(dbUrl, dbUser, dbPassword)
            }
            Dialect.SQLITE -> {
                logger.info("Creating tables for sqlite database at: $dbUrl")
                transaction { SchemaUtils.create(*orchestratorTables) }
            }
        }
        warnIfSchemaOutdated(dialect)
        logger.info("Database initialized successfully using driver=${dialect.driverClassName}")
    }

    /**
     * The DDL Exposed would run to make the connected database match [orchestratorTables].
     * Only computed, never executed.
     */
    fun pendingSchemaChanges(): List<String> = transaction {
        MigrationUtils.statementsRequiredForDatabaseMigration(*orchestratorTables, withLogs = false)
            // SQLite backs composite primary keys with internal `sqlite_autoindex_*` indexes, which
            // Exposed sees as unmapped and proposes to drop; SQLite does not even allow that.
            .filterNot { SQLITE_INTERNAL_INDEX_PREFIX in it }
    }

    private fun migrate(dbUrl: String, dbUser: String, dbPassword: SecretToken) {
        Flyway.configure()
            .dataSource(dbUrl, dbUser, dbPassword.reveal())
            // An existing schema without Flyway history starts at PRE_FLYWAY_SCHEMA_VERSION; an
            // empty database receives the B15 baseline.
            .baselineOnMigrate(true)
            .baselineVersion(PRE_FLYWAY_SCHEMA_VERSION)
            .load()
            .migrate()
    }

    private fun dialectOf(dbUrl: String): Dialect = when {
        dbUrl.startsWith("jdbc:postgresql:") -> Dialect.POSTGRESQL
        dbUrl.startsWith("jdbc:sqlite:") -> Dialect.SQLITE
        else -> error(
            "Unsupported JDBC URL: '$dbUrl'. " +
                    "Supported: jdbc:postgresql:..., jdbc:sqlite:..."
        )
    }

    private fun warnIfSchemaOutdated(dialect: Dialect) {
        val pendingChanges = pendingSchemaChanges()
        if (pendingChanges.isEmpty()) return

        val remedy = when (dialect) {
            Dialect.POSTGRESQL ->
                "The Flyway migrations and the tables in persistence/table disagree, or the database was changed outside of Flyway."
            // SchemaUtils.create only adds missing tables, never missing columns of existing ones.
            Dialect.SQLITE ->
                "The local SQLite database predates a schema change; delete the database file so it " +
                        "is recreated on the next start."
        }
        logger.warn(
            "Database schema does not match the Exposed table definitions. $remedy " +
                    "Statements Exposed would need to run:\n" + pendingChanges.joinToString("\n")
        )
    }
}
