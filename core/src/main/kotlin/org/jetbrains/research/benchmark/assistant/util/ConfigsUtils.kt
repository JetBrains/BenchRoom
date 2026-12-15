package org.jetbrains.research.benchmark.assistant.util

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.util.findLocalConfigFile
import org.jetbrains.research.benchmark.assistant.common.util.getProperty
import java.io.StringReader
import java.util.Properties

private val logger = LoggerFactory.createFileLogger()

internal fun loadEnv(resourceFileName: String): Properties {
    val merged = loadPropertiesFileFromResources(resourceFileName)

    // Load from env and override duplicates (env wins)
    val envProps = loadPropertiesFileFromEnv(resourceFileName).getOrNull()
    if (envProps != null) {
        for (key in envProps.stringPropertyNames()) {
            merged.setProperty(key, envProps.getProperty(key))
        }
    }

    return merged
}

// The optional secret config may be absent; in that case, lookups use environment variables only.
private fun loadPropertiesFileFromResources(resourceFileName: String): Properties {
    val properties = Properties()
    val inputStream = object {}.javaClass.classLoader.getResourceAsStream("config/$resourceFileName")
        ?: findLocalConfigFile(resourceFileName)?.inputStream()
        ?: return properties
    inputStream.use { properties.load(it) }
    return properties
}

private fun loadPropertiesFileFromEnv(resourceFileName: String): Result<Properties> = runCatching {
    val properties = Properties()
    val envVarName = resourceFileName.removePrefix("env.")
    val content = System.getenv(envVarName)
        ?: throw IllegalArgumentException("Environment variable not set: $envVarName")
    properties.load(StringReader(content))
    properties
}

private fun secretOrNull(key: String): String? =
    System.getenv(key) ?: loadEnv(Const.Environment.SECRET_CONFIG).getProperty(key)

data class LiteLLMConfig(
    val baseUrl: String,
    val apiKey: String,
) {
    companion object {
        fun load() = LiteLLMConfig(
            baseUrl = secretOrNull("LITELLM_BASE_URL")
                ?: throw IllegalArgumentException("Could not find LiteLLM base URL in ${Const.Environment.SECRET_CONFIG}"),
            apiKey = secretOrNull("LITELLM_API_KEY")
                ?: throw IllegalArgumentException("Could not find LiteLLM api key in ${Const.Environment.SECRET_CONFIG}"),
        )
    }
}

fun getGitHubToken(): String = System.getenv("GITHUB_TOKEN")
    ?: loadEnv(Const.Environment.SECRET_CONFIG).getProperty("GITHUB_TOKEN")
    ?: throw IllegalArgumentException("Could not find GitHub token in ${Const.Environment.SECRET_CONFIG}")

internal fun getYouTrackToken(): String = System.getenv("YOUTRACK_TOKEN")
    ?: loadEnv(Const.Environment.SECRET_CONFIG).getProperty("YOUTRACK_TOKEN")
    ?: throw IllegalArgumentException("Could not find YouTrack token in ${Const.Environment.SECRET_CONFIG}")


/**
 * The Jira token is optional: reading issues from a public Jira instance needs no credentials.
 */
internal fun getJiraTokenOrNull(): String? = secretOrNull("JIRA_TOKEN")

internal fun getDockerHubToken(): String = System.getenv("DOCKER_HUB_TOKEN")
    ?: loadEnv(Const.Environment.SECRET_CONFIG).getProperty("DOCKER_HUB_TOKEN")
    ?: throw IllegalArgumentException("Could not find Docker Hub token in ${Const.Environment.SECRET_CONFIG}")

internal fun getDockerHubUsername(): String = System.getenv("DOCKER_HUB_USERNAME")
    ?: loadEnv(Const.Environment.SECRET_CONFIG).getProperty("DOCKER_HUB_USERNAME")
    ?: throw IllegalArgumentException("Could not find Docker Hub username in ${Const.Environment.SECRET_CONFIG}")

internal data class DockerRegistryCredentials(
    val username: String,
    val password: String,
)

fun getOrchestratorServiceBaseUrl(properties: Properties? = null): String =
    getProperty(key = "ORCHESTRATOR_BASE_URL", properties) ?: "http://localhost:8080"

private val garTokenTemplate = object {}.javaClass.classLoader.getResourceAsStream("config/gar_sa_token_template.json")
    ?.bufferedReader()
    ?.readText()
    ?: throw IllegalArgumentException("GAR Service account template not available")

private val garServiceAccountKeys = listOf(
    "GAR_SA_PROJECT_ID", "GAR_SA_PRIVATE_KEY_ID", "GAR_SA_PRIVATE_KEY", "GAR_SA_CLIENT_EMAIL", "GAR_SA_CLIENT_ID",
)

internal fun getGarCredentialsFromConfig(
    environment: (String) -> String? = System::getenv,
    properties: Properties = loadEnv(Const.Environment.SECRET_CONFIG),
): DockerRegistryCredentials {
    fun getGarSecret(key: String): String =
        getProperty(key, properties, environment = environment)?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("$key in ${Const.Environment.SECRET_CONFIG}")

    val projectId = getGarSecret("GAR_SA_PROJECT_ID")
    val privateKeyId = getGarSecret("GAR_SA_PRIVATE_KEY_ID")
    val privateKey = getGarSecret("GAR_SA_PRIVATE_KEY")
        // This is kinda dirty but necessary for authentication to work. When copy-pasting the private key in the
        // secret properties, the newlines become unescaped unfortunately.
        .replace("\n", "\\n")
    val clientEmail = getGarSecret("GAR_SA_CLIENT_EMAIL")
    val clientId = getGarSecret("GAR_SA_CLIENT_ID")

    val password = garTokenTemplate
        .replace($$"${PROJECT_ID}", projectId)
        .replace($$"${PRIVATE_KEY_ID}", privateKeyId)
        .replace($$"${PRIVATE_KEY}", privateKey)
        .replace($$"${CLIENT_EMAIL}", clientEmail)
        .replace($$"${CLIENT_ID}", clientId)


    return DockerRegistryCredentials(
        username = "_json_key",
        password = password
    )
}

/** A partially configured service account is an error, not permission to use a different local account. */
internal fun getGarServiceAccountCredentialsOrNull(
    environment: (String) -> String? = System::getenv,
    properties: Properties = loadEnv(Const.Environment.SECRET_CONFIG),
): DockerRegistryCredentials? {
    if (garServiceAccountKeys.all { getProperty(it, properties, environment = environment).isNullOrBlank() }) return null
    return getGarCredentialsFromConfig(environment, properties)
}

internal fun garCredentialsAreSet(): Boolean {
    return garServiceAccountKeys.all { key ->
        (System.getenv(key) ?: loadEnv(Const.Environment.SECRET_CONFIG).getProperty(key)) != null
    }
}
