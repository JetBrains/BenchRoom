package org.jetbrains.research.benchmark.assistant.docker.content.bake

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.research.benchmark.assistant.util.Const
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.util.createFileLogger
import kotlin.time.Duration.Companion.minutes

private val logger = LoggerFactory.createFileLogger()

private val scanForLeakedCredentials = BakeScript("common/scan-for-leaked-credentials.sh", 30.minutes)

/**
 * Runs in the bake's container right after [prepareForCommit]: the check that the scrub found every credential. The values
 * reach the scan as environment variables of its exec only, and its output names variables and files, never values.
 * A scan that could not read a candidate file fails as a leak would: an incomplete scan proves nothing.
 *
 * @param tokens the secret values by name; one shorter than 8 characters would match half the tree, and is no token
 * @param tools the selected build tools, each of which may scan where it leaves credentials of its own
 * @throws BakeFailedException when a credential is left, or the scan cannot tell
 */
internal suspend fun scanForLeakedCredentials(
    bake: BakeSteps,
    tokens: Map<String, String>,
    tools: Set<BuildToolBakeSupport> = emptySet(),
) {
    val scanned = tokens.filterValues { it.length >= 8 }
    if (scanned.size < tokens.size) logger.info { "Leak scan: no value long enough to look for in ${(tokens - scanned.keys).keys}" }
    val (exitCode, output) = bake.run(scanForLeakedCredentials, scanEnvironment(bake, scanned))
    checkLeakScan("credential leak scan", exitCode)
    val dockerConfigs = output.lines().map { it.trim() }.filter { it.startsWith(DOCKER_CONFIG_CANDIDATE) }
        .map { it.removePrefix(DOCKER_CONFIG_CANDIDATE) }
    for (path in dockerConfigs) {
        val content = bake.readFile(path) ?: throw BakeFailedException("Could not read $path to check it for Docker registry credentials")
        if (hasDockerRegistryCredentials(content)) {
            logger.warning { "LEAK: Docker registry credentials in $path" }
            throw BakeFailedException("Docker registry credentials are still in $path in container C, so it is not committed")
        }
    }
    for (tool in tools) tool.scanForLeakedCredentials(bake, scanned)
}

/** What a leak scan script reads: the values, the variables that hold them, and the home it scans. */
internal fun scanEnvironment(bake: BakeSteps, tokens: Map<String, String>): Map<String, String> =
    tokens + mapOf("HOME_DIR" to bake.home, "SCAN_VARIABLES" to tokens.keys.joinToString("\n"))

/** Fails the bake on a leak scan script's [exitCode]: 1 is a leak, anything else but 0 an incomplete scan. */
internal fun checkLeakScan(scan: String, exitCode: Int) {
    val reason = when (exitCode) {
        0 -> return
        1 -> "A credential is still readable in container C, so it is not committed; see the LEAK lines in the log"
        -1 -> "The $scan timed out"
        else -> "The $scan could not complete (exit code $exitCode), so container C is not committed"
    }
    throw BakeFailedException(reason)
}

private const val DOCKER_CONFIG_CANDIDATE = "docker-config-candidate:"

/**
 * Whether [configJson] is a Docker client config with a registry credential: an `auths` entry with an `auth`, a
 * `password`, an `identitytoken` or a `registrytoken`. A file that is not JSON, or not shaped like Docker's config,
 * is some other program's `config.json`, which the raw-value scan covers.
 */
private fun hasDockerRegistryCredentials(configJson: String): Boolean {
    val auths = runCatching { Json.parseToJsonElement(configJson) }.getOrNull()
        ?.let { it as? JsonObject }?.get("auths") as? JsonObject ?: return false
    return auths.values.any { entry ->
        val fields = entry as? JsonObject ?: return@any false
        listOf("auth", "password", "identitytoken", "registrytoken").any { key ->
            (fields[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.isNotBlank() == true
        }
    }
}

/**
 * The committed image must start like an image that was never baked, with the init script and `tail -f /dev/null` as
 * its own user, and carry no credential in its environment, where the Dockerfile itself could have put one.
 *
 * @param credentialNames every name and alias of a credential, which must not have a value in the environment
 * @param expectedUser the user of the image the bake started from, empty for root
 * @return why the image must not be published, or `null`
 */
internal suspend fun checkCommittedImage(imageTag: String, credentialNames: Set<String>, expectedUser: String): String? {
    val config = DockerContainerService.imageConfig(imageTag)
    val entrypoint = config.entrypoint?.toList()
    val cmd = config.cmd?.toList()
    if (entrypoint != listOf(Const.Docker.DOCKER_INIT_SCRIPT_PATH)) return "Unexpected entrypoint in $imageTag: $entrypoint"
    if (cmd != listOf("tail", "-f", "/dev/null")) return "Unexpected command in $imageTag: $cmd"
    if (config.user.orEmpty() != expectedUser) return "$imageTag runs as '${config.user.orEmpty()}' instead of its base image's user '$expectedUser'"
    val leaked = config.env.orEmpty()
        .map { it.substringBefore('=') to it.substringAfter('=', "") }
        .filter { (key, value) -> key in credentialNames && value.isNotEmpty() }
        .map { it.first }
    return if (leaked.isEmpty()) null else "$imageTag carries credentials in its environment: $leaked"
}
