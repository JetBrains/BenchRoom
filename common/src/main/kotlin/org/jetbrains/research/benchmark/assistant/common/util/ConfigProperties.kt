package org.jetbrains.research.benchmark.assistant.common.util

import java.io.File
import java.util.Properties

private const val LOCAL_CONFIG_DIRECTORY = "core/src/main/resources/config"

/** Reads a config value from the environment first, then from each of [properties] in order. */
fun getProperty(key: String, vararg properties: Properties?, environment: (String) -> String? = System::getenv): String? =
    environment(key) ?: properties.firstNotNullOfOrNull { it?.getProperty(key) }

/**
 * Finds a git-ignored local config file such as `env.secret.properties` in the source tree, or null
 * when it is absent. The build keeps that file out of packaged resources, so it is read from disk.
 * [workingDirectory] may be the repository root or a module directory.
 */
fun findLocalConfigFile(fileName: String, workingDirectory: File = File(".")): File? =
    sequenceOf(workingDirectory, File(workingDirectory, ".."))
        .map { File(it, "$LOCAL_CONFIG_DIRECTORY/$fileName") }
        .firstOrNull(File::isFile)

/**
 * Credentials (username to plaintext password) the TeamCity pipeline worker uses to
 * authenticate against the orchestrator via HTTP Basic, or null when not configured.
 *
 * The orchestrator injects these as trigger-time build parameters; the same pair is what the
 * orchestrator itself accepts for the `teamcity` service account.
 */
fun getTeamCityServiceCredentials(properties: Properties? = null): Pair<String, String>? {
    val username = getProperty("ORCHESTRATOR_SERVICE_TEAMCITY_USER", properties) ?: return null
    val password = getProperty("ORCHESTRATOR_SERVICE_TEAMCITY_PASSWORD", properties) ?: return null
    return username to password
}
