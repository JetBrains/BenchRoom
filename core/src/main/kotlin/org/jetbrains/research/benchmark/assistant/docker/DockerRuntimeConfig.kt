package org.jetbrains.research.benchmark.assistant.docker

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.GitCredentialConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MountConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MountType
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.Path as KPath

internal data class DockerRuntimeConfig(
    val image: DockerImage,
    val mounts: Map<String, String> = emptyMap(),
    val postCloneScript: Path? = null,
    val isDockerInDocker: Boolean = false,
    val repositoryInImage: Boolean = false,
    val envPassthrough: List<String> = emptyList(),
    val gitCredentials: List<GitCredentialConfig> = emptyList(),
)

internal suspend fun DockerConfig.build(): DockerRuntimeConfig {
    val dockerImage = DockerImage.fromDockerfile(
        tag = image.dockerImageTag,
        dockerfilePath = Path.of(image.dockerfileDirectory),
        agentExplanation = image.agentExplanation,
        platform = image.buildPlatform,
        isDockerInDocker = isDockerInDocker
    )

    val mountsMap = DockerMountBuilder.buildMounts(mounts)

    return DockerRuntimeConfig(
        image = dockerImage,
        mounts = mountsMap,
        postCloneScript = postCloneScript?.let { Path.of(it) },
        isDockerInDocker = isDockerInDocker,
        repositoryInImage = repositoryInImage,
        envPassthrough = envPassthrough,
        gitCredentials = gitCredentials,
    )
}

internal object DockerMountBuilder {
    private val logger = LoggerFactory.create(DockerMountBuilder::class)

    // Docker's rule for volume names
    private val VOLUME_NAME = Regex("[a-zA-Z0-9][a-zA-Z0-9_.-]+")

    suspend fun buildMounts(mountConfigs: List<MountConfig>): Map<String, String> = withContext(Dispatchers.IO) {
        val mountsMap = mutableMapOf<String, String>()
        val userHome = System.getProperty("user.home")

        for (mount in mountConfigs) {
            if (mount.type == MountType.VOLUME) {
                // Docker reads a source containing '/' as a host path: reject it, or a path here would become a bind mount.
                require(VOLUME_NAME.matches(mount.machinePath)) { "Invalid Docker volume name: ${mount.machinePath}" }
                mountsMap[mount.machinePath] = mount.containerPath
                continue
            }
            val expandedPath = mount.machinePath.replace("~", userHome)
            val machinePath = KPath(expandedPath)
            val absolutePath = machinePath.toAbsolutePath()
            if (mount.createIfNotExists) {
                absolutePath.createDirectories()
                mountsMap[absolutePath.toString()] = mount.containerPath
            } else {
                if (Files.exists(absolutePath)) {
                    mountsMap[absolutePath.toString()] = mount.containerPath
                } else {
                    logger.warning { "Mount skipped: $absolutePath does not exist (create_if_not_exists is false)" }
                }
            }
        }
        mountsMap
    }
}
