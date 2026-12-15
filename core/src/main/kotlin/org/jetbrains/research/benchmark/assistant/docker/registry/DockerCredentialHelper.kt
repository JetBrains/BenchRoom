package org.jetbrains.research.benchmark.assistant.docker.registry

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.research.benchmark.assistant.util.DockerRegistryCredentials
import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/** Reads only the Docker config, so it can check the setup at startup without fetching a token. */
internal fun dockerCredentialHelperName(
    registry: String,
    configDirectory: Path = defaultDockerConfigDirectory(),
): String {
    val configFile = configDirectory.resolve("config.json")
    require(Files.isRegularFile(configFile)) {
        "No Docker config at $configFile. Run gcloud auth configure-docker $registry, or configure GAR_SA_* credentials."
    }
    val helper = try {
        val config = Json.parseToJsonElement(Files.readString(configFile)).jsonObject
        config["credHelpers"]?.jsonObject?.get(registry)?.jsonPrimitive?.contentOrNull
            ?: config["credsStore"]?.jsonPrimitive?.contentOrNull
    } catch (_: IllegalArgumentException) {
        // Never attach JSON parsing errors: the Docker config can contain credentials.
        throw IllegalArgumentException("Cannot read credential helper settings from $configFile")
    }
    require(!helper.isNullOrBlank()) {
        "No Docker credential helper for $registry in $configFile. Run gcloud auth configure-docker $registry, or configure GAR_SA_* credentials."
    }
    require(helper.matches(Regex("[A-Za-z0-9._-]+"))) { "Invalid Docker credential helper name in $configFile" }
    return helper
}

/** Docker's helper protocol: send the registry on stdin, receive Username/Secret JSON on stdout. */
internal suspend fun dockerHelperCredentials(
    registry: String,
    configDirectory: Path = defaultDockerConfigDirectory(),
    runHelper: suspend (String, String) -> TerminalCommandRunner.CommandResult = { helper, server ->
        TerminalCommandRunner.runCommand("docker-credential-$helper", "get", input = "$server\n")
    },
): DockerRegistryCredentials = withContext(Dispatchers.IO) {
    val helper = dockerCredentialHelperName(registry, configDirectory)
    val result = try {
        withTimeout(30.seconds) { runHelper(helper, registry) }
    } catch (_: TimeoutCancellationException) {
        throw IllegalStateException("docker-credential-$helper timed out for $registry")
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        throw IllegalStateException("Could not run docker-credential-$helper. Check that it is installed and available on PATH.")
    }
    check(result.exitCode == 0) {
        // Helper stdout/stderr can contain secrets, so neither is included in exceptions or logs.
        "docker-credential-$helper failed for $registry (exit ${result.exitCode}). Check your helper login (gcloud auth login for gcloud)."
    }
    val credentials = try {
        val json = Json.parseToJsonElement(result.output).jsonObject
        val username = json["Username"]?.jsonPrimitive?.contentOrNull
        val secret = json["Secret"]?.jsonPrimitive?.contentOrNull
        require(!username.isNullOrBlank() && !secret.isNullOrBlank())
        DockerRegistryCredentials(username, secret)
    } catch (_: IllegalArgumentException) {
        throw IllegalStateException("docker-credential-$helper returned invalid credentials for $registry")
    }
    credentials
}

private fun defaultDockerConfigDirectory(): Path =
    Path.of(System.getenv("DOCKER_CONFIG") ?: "${System.getProperty("user.home")}/.docker")
