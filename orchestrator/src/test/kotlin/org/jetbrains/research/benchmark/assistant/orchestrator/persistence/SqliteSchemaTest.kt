package org.jetbrains.research.benchmark.assistant.orchestrator.persistence

import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SqliteSchemaTest {

    @TempDir
    lateinit var tempDir: Path

    private val dbUrl by lazy { "jdbc:sqlite:${tempDir.resolve("orchestrator.db")}" }

    @Test
    fun `init creates the full schema in a new SQLite database`() {
        initDatabase()

        assertEquals(orchestratorTables.map { it.tableName }.sorted(), tableNames())
        assertEquals(emptyList(), DatabaseFactory.pendingSchemaChanges())
    }

    @Test
    fun `an SQLite database missing a column is reported as outdated`() {
        initDatabase()
        runSql("ALTER TABLE main_configs DROP COLUMN jira_url")

        initDatabase()

        assertTrue(DatabaseFactory.pendingSchemaChanges().any { "jira_url" in it })
    }

    private fun initDatabase() = DatabaseFactory.init(dbUrl, "orchestrator", SecretToken("orchestrator"))

    private fun runSql(sql: String) {
        DriverManager.getConnection(dbUrl).use { connection ->
            connection.createStatement().use { it.execute(sql) }
        }
    }

    private fun tableNames(): List<String> = DriverManager.getConnection(dbUrl).use { connection ->
        connection.metaData.getTables(null, null, "%", arrayOf("TABLE")).use { tables ->
            buildList { while (tables.next()) add(tables.getString("TABLE_NAME")) }
        }
    }.sorted()
}
