package org.jetbrains.research.benchmark.assistant.orchestrator

import org.jetbrains.research.benchmark.assistant.orchestrator.auth.BasicAuthCredentials
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.TEAMCITY_WEBHOOK_SERVICE
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class OrchestratorConfigTest {
    private companion object {
        const val TEAMCITY_URL = "https://teamcity.example"
        const val TEAMCITY_TOKEN = "test-teamcity-token"
        const val TEAMCITY_BUILD_CONFIG_ID = "Example_Build"
        const val DB_USER_KEY = "ORCHESTRATOR_DB_USER"
        const val DB_USER = "orchestrator"
        const val SQLITE_URL = "jdbc:sqlite:./orchestrator.db"
        const val POSTGRES_URL = "jdbc:postgresql://localhost:5432/orchestrator"
    }

    @Test
    fun `database credential is optional for sqlite`() {
        assertEquals("", OrchestratorConfig.loadDatabaseCredential(DB_USER_KEY, SQLITE_URL, properties()))
    }

    @Test
    fun `database credential is required for postgresql`() {
        val error = assertFailsWith<IllegalStateException> {
            OrchestratorConfig.loadDatabaseCredential(DB_USER_KEY, POSTGRES_URL, properties())
        }

        assertEquals("$DB_USER_KEY must be set", error.message)
    }

    @Test
    fun `loads configured database credential`() {
        val configured = properties(DB_USER_KEY to DB_USER)

        assertEquals(DB_USER, OrchestratorConfig.loadDatabaseCredential(DB_USER_KEY, SQLITE_URL, configured))
        assertEquals(DB_USER, OrchestratorConfig.loadDatabaseCredential(DB_USER_KEY, POSTGRES_URL, configured))
    }

    @Test
    fun `teamcity configuration is disabled unless explicitly enabled`() {
        assertNull(OrchestratorConfig.loadTeamCityConfiguration(properties()))
        assertNull(OrchestratorConfig.loadTeamCityConfiguration(properties("TEAMCITY_ENABLED" to "false")))
    }

    @Test
    fun `loads explicitly configured teamcity integration`() {
        val config = assertNotNull(
            OrchestratorConfig.loadTeamCityConfiguration(
                properties(
                    "TEAMCITY_ENABLED" to "true",
                    "TEAMCITY_URL" to TEAMCITY_URL,
                    "TEAMCITY_TOKEN" to TEAMCITY_TOKEN,
                    "TEAMCITY_BUILD_BRANCH" to "main",
                    "TEAMCITY_BUILD_CONFIG_ID" to TEAMCITY_BUILD_CONFIG_ID,
                )
            )
        )

        assertEquals(TEAMCITY_URL, config.url)
        assertEquals(TEAMCITY_TOKEN, config.token.reveal())
        assertEquals("main", config.buildBranch)
        assertEquals(TEAMCITY_BUILD_CONFIG_ID, config.buildConfigId)
    }

    @Test
    fun `requires operator teamcity build configuration when enabled`() {
        val error = assertFailsWith<IllegalStateException> {
            OrchestratorConfig.loadTeamCityConfiguration(
                properties(
                    "TEAMCITY_ENABLED" to "true",
                    "TEAMCITY_URL" to TEAMCITY_URL,
                    "TEAMCITY_TOKEN" to TEAMCITY_TOKEN,
                )
            )
        }

        assertEquals("TEAMCITY_BUILD_CONFIG_ID must be set when TEAMCITY_ENABLED=true", error.message)
    }

    @Test
    fun `loads smoke user credentials`() {
        val credentials = assertIs<BasicAuthCredentials.UserCredentials>(
            OrchestratorConfig.loadBasicAuthCredentials(
                properties(
                    "ORCHESTRATOR_SMOKE_USER_NAME" to "smoke-ci",
                    "ORCHESTRATOR_SMOKE_USER_EMAIL" to "dev@localhost",
                    "ORCHESTRATOR_SMOKE_USER_PASSWORD" to "secret",
                )
            ).single()
        )

        assertEquals("smoke-ci", credentials.username)
        assertEquals("secret", credentials.password.reveal())
        assertEquals("dev@localhost", credentials.email)
    }

    @Test
    fun `rejects incomplete smoke user credentials`() {
        val error = assertFailsWith<IllegalArgumentException> {
            OrchestratorConfig.loadBasicAuthCredentials(
                properties(
                    "ORCHESTRATOR_SMOKE_USER_NAME" to "smoke-ci",
                    "ORCHESTRATOR_SMOKE_USER_EMAIL" to "dev@localhost",
                )
            )
        }

        assertEquals("ORCHESTRATOR_SMOKE_USER_PASSWORD must be set", error.message)
    }

    @Test
    fun `loads teamcity webhook service credentials`() {
        val credentials = assertIs<BasicAuthCredentials.ServiceCredentials>(
            OrchestratorConfig.loadBasicAuthCredentials(
                properties(
                    "ORCHESTRATOR_SERVICE_TEAMCITY_WEBHOOK_USER" to "teamcity-webhook",
                    "ORCHESTRATOR_SERVICE_TEAMCITY_WEBHOOK_PASSWORD" to "secret",
                )
            ).single()
        )

        assertEquals(TEAMCITY_WEBHOOK_SERVICE, credentials.serviceName)
        assertEquals("teamcity-webhook", credentials.username)
        assertEquals("secret", credentials.password.reveal())
    }

    @Test
    fun `skips teamcity webhook credentials without a password`() {
        val credentials = OrchestratorConfig.loadBasicAuthCredentials(
            properties("ORCHESTRATOR_SERVICE_TEAMCITY_WEBHOOK_USER" to "teamcity-webhook")
        )

        assertEquals(emptyList(), credentials)
    }

    private fun properties(vararg values: Pair<String, String>) = Properties().apply {
        values.forEach { (key, value) -> setProperty(key, value) }
    }
}
