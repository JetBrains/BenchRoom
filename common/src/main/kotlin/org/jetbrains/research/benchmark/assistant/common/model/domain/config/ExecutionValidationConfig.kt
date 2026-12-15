package org.jetbrains.research.benchmark.assistant.common.model.domain.config

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.jsonPrimitive

/** Reusable validation settings; execution parallelism lives in [RunParameters]. */
@Serializable
data class ExecutionValidationConfig(
    @SerialName("clone_method")
    @Serializable(with = CloneMethodSerializer::class)
    val cloneMethod: CloneMethod,
    @SerialName("validation_strategy")
    val validationStrategy: ValidationStrategy = ValidationStrategy.SWE_BENCH,
    @SerialName("image_saving")
    val imageSaver: ImageSavingConfig,
    @SerialName("max_docker_repair_attempts")
    val maxRepairAttempts: Int,
    @SerialName("cache_housekeeping")
    val cacheHousekeeping: CacheHousekeepingConfig = CacheHousekeepingConfig(),
    /** The TeamCity agents the orchestrator runs this preset's validation builds on; a local run ignores it. */
    @SerialName("agent_profile")
    val agentProfile: AgentProfile = AgentProfile.STANDARD,
    @SerialName("execution_timeout_minutes")
    val executionTimeoutMinutes: Int = 100,
) {
    init {
        require(executionTimeoutMinutes > 0) { "execution_timeout_minutes must be positive" }
    }

    companion object
}

@Serializable
enum class ValidationStrategy { SWE_BENCH, BUILDABLE_CHECK }

@Serializable
enum class AgentProfile { STANDARD }

enum class CloneMethod {
    HTTP, SSH
}

object CloneMethodSerializer : KSerializer<CloneMethod> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("CloneMethod", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: CloneMethod) {
        encoder.encodeString(value.name)
    }

    override fun deserialize(decoder: Decoder): CloneMethod {
        val value = decoder.decodeString()
        return CloneMethod.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
            ?: throw IllegalArgumentException("Unknown clone method: $value. Valid values are: ${CloneMethod.entries.joinToString { it.name }}")
    }
}

object StringOrLinesSerializer : JsonTransformingSerializer<String?>(String.serializer().nullable) {
    override fun transformDeserialize(element: JsonElement): JsonElement =
        if (element is JsonArray) JsonPrimitive(element.joinToString("\n") { it.jsonPrimitive.content }) else element
}

@Serializable
data class MountConfig(
    @SerialName("machine_path")
    val machinePath: String,
    @SerialName("container_path")
    val containerPath: String,
    @SerialName("create_if_not_exists")
    val createIfNotExists: Boolean,
    /**
     * [MountType.VOLUME]: [machinePath] is the name of a Docker volume. Docker Desktop on macOS serves bind mounts from
     * the case-insensitive host file system; caches whose contents differ only in case (Bazel's external repositories)
     * need a volume there.
     */
    @SerialName("type")
    val type: MountType = MountType.BIND,
)

@Serializable
enum class MountType {
    @SerialName("bind")
    BIND,

    /** Created empty by Docker if it does not exist, so [MountConfig.createIfNotExists] does not apply. */
    @SerialName("volume")
    VOLUME,
}

@Serializable
data class DockerConfig(
    @SerialName("image")
    val image: DockerImageConfig,
    @SerialName("mounts")
    val mounts: List<MountConfig>,
    @SerialName("post_clone_script")
    val postCloneScript: String?,
    @SerialName("is_docker_in_docker")
    val isDockerInDocker: Boolean,
    /** The image already contains the repository (full `.git`) in its working directory: check out instead of cloning. */
    @SerialName("repository_in_image")
    val repositoryInImage: Boolean = false,
    /** Names of host environment variables passed to the container (e.g. credentials the build needs at runtime). */
    @SerialName("env_passthrough")
    val envPassthrough: List<String> = emptyList(),
    /** Skip rebuilding and re-validating the generated Dockerfile (too expensive for very large repositories). */
    @SerialName("skip_container_validation")
    val skipContainerValidation: Boolean = false,
    /** Bazel's test log directory (relative to the working directory): F2P / P2P per test method from its test.xml files. */
    @SerialName("bazel_testlogs")
    val bazelTestlogs: String? = null,
    /**
     * Credentials for repositories fetched over HTTPS, per host: the clone, and the checkout of a commit the image
     * lacks, give git the login from these host environment variables for that one command. Only that command's
     * `docker exec` gets the variables: the container and its other commands don't, unless [envPassthrough] also
     * lists them.
     */
    @SerialName("git_credentials")
    val gitCredentials: List<GitCredentialConfig> = emptyList(),
) {
    init {
        require(gitCredentials.map { it.host.lowercase() }.toSet().size == gitCredentials.size) {
            "git_credentials names a host more than once: ${gitCredentials.map { it.host }}"
        }
    }
}

/**
 * The login git uses for `https://[host]/…`, read from the host environment variables [usernameEnv] and
 * [passwordEnv] (an access token, for instance). Only the variables' names are configured, and only their names reach
 * a command, a recorded action or a generated Dockerfile.
 */
@Serializable
data class GitCredentialConfig(
    @SerialName("host")
    val host: String,
    @SerialName("username_env")
    val usernameEnv: String,
    @SerialName("password_env")
    val passwordEnv: String,
) {
    init {
        // The three end up in shell commands and Dockerfile mounts unquoted.
        require(HOST.matches(host)) { "Invalid git credential host: $host" }
        require(ENV_NAME.matches(usernameEnv)) { "Invalid environment variable name: $usernameEnv" }
        require(ENV_NAME.matches(passwordEnv)) { "Invalid environment variable name: $passwordEnv" }
    }

    /** The host's environment variables, username first. */
    val envNames: List<String> get() = listOf(usernameEnv, passwordEnv)

    /**
     * Whether git would ask this credential for [url]: an HTTPS URL of [host]. Git matches the port too, so a URL with
     * a port needs `host:port` here.
     */
    fun appliesTo(url: String): Boolean = httpsAuthority(url)?.equals(host, ignoreCase = true) == true

    private companion object {
        val HOST = Regex("[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?(:\\d{1,5})?")
        val ENV_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
        val HTTPS_URL = Regex("https://(?:[^@/]*@)?([^/@]+)(?:/.*)?", RegexOption.IGNORE_CASE)

        fun httpsAuthority(url: String): String? = HTTPS_URL.matchEntire(url)?.groupValues?.get(1)
    }
}

/** The credential that applies to [url], if any. */
fun List<GitCredentialConfig>.forUrl(url: String): GitCredentialConfig? = firstOrNull { it.appliesTo(url) }

@Serializable
data class DockerImageConfig(
    @SerialName("dockerfile_directory")
    val dockerfileDirectory: String,
    @SerialName("docker_image_tag")
    val dockerImageTag: String,
    /** In JSON either a string or a list of strings; a list is joined with newlines. */
    @SerialName("agent_explanation")
    @Serializable(with = StringOrLinesSerializer::class)
    val agentExplanation: String?,
    @SerialName("build_platform")
    val buildPlatform: String?,
)

@Serializable
data class ImageSavingConfig(
    @SerialName("method")
    @Serializable(with = ImageSavingMethodSerializer::class)
    val method: ImageSavingMethod = ImageSavingMethod.NONE,
    @SerialName("registry")
    val registryConfig: DockerRegistryConfig,
    @SerialName("image_tag")
    val tag: String,
)

enum class ImageSavingMethod {
    NONE,
    COMMIT,
    PUSH,
    COMMIT_AND_PUSH,
}

enum class DockerRegistryCredentialType {
    GAR,
}

@Serializable
data class DockerRegistryConfig(
    val registry: String,
    val repository: String,
    @SerialName("credentials")
    val credentials: DockerRegistryCredentialType
)

private object ImageSavingMethodSerializer : KSerializer<ImageSavingMethod> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("ImageSavingMethod", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: ImageSavingMethod) {
        encoder.encodeString(value.name)
    }

    override fun deserialize(decoder: Decoder): ImageSavingMethod {
        val value = decoder.decodeString()
        return ImageSavingMethod.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
            ?: throw IllegalArgumentException("Unknown image saving method: $value. Valid values are: ${ImageSavingMethod.entries.joinToString { it.name }}")
    }
}
