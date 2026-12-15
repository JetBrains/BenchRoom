package org.jetbrains.research.benchmark.assistant.orchestrator

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.research.benchmark.assistant.common.util.findLocalConfigFile
import org.jetbrains.research.benchmark.assistant.common.util.getProperty
import org.jetbrains.research.benchmark.assistant.common.util.getTeamCityServiceCredentials as getTeamCityCredentialsPair
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.BasicAuthCredentials
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.TEAMCITY_WEBHOOK_SERVICE
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import java.util.Properties

/**
 * Configuration for the orchestrator, loaded from environment variables.
 * Optional integrations and authentication default to local-development settings.
 */
data class TeamCityConfiguration(
    val url: String,
    val token: SecretToken,
    val buildBranch: String?,
    val buildConfigId: String,
)

data class OrchestratorConfig(
    val serverPort: Int,
    val dbUrl: String,
    val dbUser: String,
    val dbPassword: SecretToken,
    val orchestratorBaseUrl: String,
    val teamCityConfig: TeamCityConfiguration?,
    // When enabled, /api requests must carry a Google access token that verifies against Google.
    // When disabled for local development, requests are attributed to devUserEmail instead.
    val authEnabled: Boolean,
    val devUserEmail: String,
    val smokeModeEnabled: Boolean,
    // Whether starting a run first checks its LLM token to reject an expired one up front.
    val tokenCheckEnabled: Boolean,
    // Optional fallback user tokens for LOCAL runs: when non-blank (typically via env.secret.properties),
    // requests may omit credentials and these are used instead.
    val defaultGithubToken: SecretToken,
    // Optional fallback values for the non-mandatory inputs (local runs).
    val defaultLitellmToken: SecretToken,
    val defaultLitellmBaseUrl: String?,
    val defaultYoutrackToken: SecretToken,
    // Credentials allowed to authenticate via HTTP Basic Auth. Entries with an authenticated
    // user email resolve to a User identity; all others resolve to a Service identity.
    val basicAuthCredentials: List<BasicAuthCredentials>,
) {
    companion object {
        private const val SECRET_PROPERTIES_FILE = "env.secret.properties"
        private const val SQLITE_URL_PREFIX = "jdbc:sqlite:"

        suspend fun fromEnvironment(): OrchestratorConfig {
            val properties = loadSecretProperties()
            val teamCityConfig = loadTeamCityConfiguration(properties)
            val dbUrl = getProperty("ORCHESTRATOR_DB_URL", properties) ?: error("ORCHESTRATOR_DB_URL must be set")
            return OrchestratorConfig(
                serverPort = getProperty("ORCHESTRATOR_PORT", properties)?.toInt() ?: error("ORCHESTRATOR_PORT must be set"),
                dbUrl = dbUrl,
                dbUser = loadDatabaseCredential("ORCHESTRATOR_DB_USER", dbUrl, properties),
                dbPassword = SecretToken(loadDatabaseCredential("ORCHESTRATOR_DB_PASSWORD", dbUrl, properties)),
                orchestratorBaseUrl = getProperty(key = "ORCHESTRATOR_BASE_URL", properties) ?: error("ORCHESTRATOR_BASE_URL must be set"),
                teamCityConfig = teamCityConfig,
                authEnabled = getProperty("AUTH_ENABLED", properties)?.toBoolean() ?: false,
                devUserEmail = getProperty("DEV_USER_EMAIL", properties) ?: "dev@localhost",
                smokeModeEnabled = getProperty("SMOKE_MODE_ENABLED", properties)?.toBoolean() ?: false,
                tokenCheckEnabled = getProperty("TOKEN_CHECK_ENABLED", properties)?.toBoolean() ?: false,
                defaultGithubToken = SecretToken(getProperty("GITHUB_TOKEN", properties) ?: ""),
                defaultLitellmToken = SecretToken(getProperty("LITELLM_API_KEY", properties) ?: ""),
                defaultLitellmBaseUrl = getProperty("LITELLM_BASE_URL", properties),
                defaultYoutrackToken = SecretToken(getProperty("YOUTRACK_TOKEN", properties) ?: ""),
                basicAuthCredentials = loadBasicAuthCredentials(properties),
            )
        }

        /** SQLite ignores the user and password, so only other databases require them. */
        internal fun loadDatabaseCredential(key: String, dbUrl: String, properties: Properties?): String =
            getProperty(key, properties)
                ?: if (dbUrl.startsWith(SQLITE_URL_PREFIX)) "" else error("$key must be set")

        private suspend fun loadSecretProperties(): Properties? = withContext(Dispatchers.IO) {
            findLocalConfigFile(SECRET_PROPERTIES_FILE)?.let { file ->
                Properties().apply { file.inputStream().use { load(it) } }
            }
        }

        internal fun loadTeamCityConfiguration(properties: Properties?): TeamCityConfiguration? {
            if (getProperty("TEAMCITY_ENABLED", properties)?.toBoolean() != true) return null
            return TeamCityConfiguration(
                url = getProperty("TEAMCITY_URL", properties)?.takeIf(String::isNotBlank)
                    ?: error("TEAMCITY_URL must be set when TEAMCITY_ENABLED=true"),
                token = SecretToken(getProperty("TEAMCITY_TOKEN", properties)?.takeIf(String::isNotBlank)
                    ?: error("TEAMCITY_TOKEN must be set when TEAMCITY_ENABLED=true")),
                buildBranch = getProperty("TEAMCITY_BUILD_BRANCH", properties),
                buildConfigId = getProperty("TEAMCITY_BUILD_CONFIG_ID", properties)?.takeIf(String::isNotBlank)
                    ?: error("TEAMCITY_BUILD_CONFIG_ID must be set when TEAMCITY_ENABLED=true"),
            )
        }

        /**
         * Loads Basic-auth credentials for service and user identities from env vars.
         * Missing credential groups are silently skipped (no credentials = Basic Auth disabled).
         * To add a new Basic-auth caller, add its entry below.
         */
        internal fun loadBasicAuthCredentials(properties: Properties?): List<BasicAuthCredentials> =
            listOfNotNull(
                getTeamCityServiceCredentials(properties),
                getTeamCityWebhookServiceCredentials(properties),
                getSmokeUserCredentials(properties),
            )

        private fun getTeamCityServiceCredentials(
            properties: Properties?,
        ): BasicAuthCredentials.ServiceCredentials? =
            getTeamCityCredentialsPair(properties)?.let { (username, password) ->
                BasicAuthCredentials.ServiceCredentials(
                    serviceName = "teamcity",
                    username = username,
                    password = SecretToken(password),
                )
            }

        // TeamCity webhook credentials are supplied by the operator as a plain Authorization header.
        private fun getTeamCityWebhookServiceCredentials(
            properties: Properties?,
        ): BasicAuthCredentials.ServiceCredentials? {
            val username = getProperty("ORCHESTRATOR_SERVICE_TEAMCITY_WEBHOOK_USER", properties)
            val password = getProperty("ORCHESTRATOR_SERVICE_TEAMCITY_WEBHOOK_PASSWORD", properties)
            if (username.isNullOrBlank() || password.isNullOrBlank()) return null
            return BasicAuthCredentials.ServiceCredentials(
                serviceName = TEAMCITY_WEBHOOK_SERVICE,
                username = username,
                password = SecretToken(password),
            )
        }

        private fun getSmokeUserCredentials(properties: Properties?): BasicAuthCredentials.UserCredentials? {
            val username = getProperty("ORCHESTRATOR_SMOKE_USER_NAME", properties)
            val email = getProperty("ORCHESTRATOR_SMOKE_USER_EMAIL", properties)
            val password = getProperty("ORCHESTRATOR_SMOKE_USER_PASSWORD", properties)
            if (username == null && email == null && password == null) return null
            require(!username.isNullOrBlank()) { "ORCHESTRATOR_SMOKE_USER_NAME must be set" }
            require(!email.isNullOrBlank()) { "ORCHESTRATOR_SMOKE_USER_EMAIL must be set" }
            require(!password.isNullOrBlank()) { "ORCHESTRATOR_SMOKE_USER_PASSWORD must be set" }
            return BasicAuthCredentials.UserCredentials(
                username = username,
                password = SecretToken(password),
                email = email,
            )
        }
    }
}
