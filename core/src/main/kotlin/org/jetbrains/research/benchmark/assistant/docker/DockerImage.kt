package org.jetbrains.research.benchmark.assistant.docker

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.research.benchmark.assistant.docker.ssh.SSHAgent
import org.jetbrains.research.benchmark.assistant.docker.ssh.SSHAgentImpl
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.deleteIfExists
import kotlin.io.path.readText
import kotlin.io.path.writeText

abstract class DockerImage(
    val tag: String,
    val agentExplanation: String?,
    val isDockerInDocker: Boolean,
) {
    private lateinit var workingDirectory: String

    suspend fun getWorkingDirectory(): String {
        if (::workingDirectory.isInitialized.not()) {
            build() // if the image does not exist, inspecting it fails
            workingDirectory = DockerContainerService.imageWorkingDirectory(tag)
        }
        return workingDirectory
    }

    abstract suspend fun getDockerFileContent(): String

    companion object {
        /**
         * Instantiates a DockerImage from an existing Dockerfile.
         *
         * Only instantiates the image but does not build it.
         */
        fun fromDockerfile(
            tag: String,
            dockerfilePath: Path,
            isDockerInDocker: Boolean = false,
            agentExplanation: String? = null,
            platform: String? = null,
            sshAgent: SSHAgent = SSHAgentImpl(),
        ): DockerImage = BuildableDockerImage(
            tag = tag,
            agentExplanation = agentExplanation,
            dockerfilePath = dockerfilePath,
            sshAgent = sshAgent,
            platform = platform,
            isDockerInDocker = isDockerInDocker,
        )

        /**
         * Instantiates a DockerImage with the instructions from [dockerfileContent].
         *
         * Use it when you don't have an existing Dockerfile.
         * If you have it, use [fromDockerfile].
         */
        fun fromDockerfileContent(
            tag: String,
            dockerfileContent: String,
            isDockerInDocker: Boolean = false,
            agentExplanation: String? = null,
            platform: String? = null,
            copyToDockerfileDir: Path? = null,
            sshAgent: SSHAgent = SSHAgentImpl()
        ): DockerImage = BuildableDockerImageFromDockerfileContent(
            tag = tag,
            agentExplanation = agentExplanation,
            isDockerInDocker = isDockerInDocker,
            platform = platform,
            dockerFileContent = dockerfileContent,
            sshAgent = sshAgent,
            copyToDockerfileDir = copyToDockerfileDir
        )

        /**
         * Instantiates a DockerImage with an empty base, starting from nothing,
         * using `FROM scratch` as the Dockerfile.
         */
        fun fromScratch(
            tag: String,
            isDockerInDocker: Boolean = false,
            agentExplanation: String? = null,
            platform: String? = null,
            sshAgent: SSHAgent = SSHAgentImpl(),
            copyToDockerfileDir: Path? = null
        ): DockerImage = BuildableDockerImageFromDockerfileContent(
            tag = tag,
            isDockerInDocker = isDockerInDocker,
            dockerFileContent = "FROM scratch",
            agentExplanation = agentExplanation,
            platform = platform,
            sshAgent = sshAgent,
            copyToDockerfileDir = copyToDockerfileDir
        )

        /**
         * Instantiates a DockerImage given the tag of an existing docker image.
         */
        fun fromTag(
            tag: String,
            isDockerInDocker: Boolean = false,
            agentExplanation: String? = null,
        ): DockerImage = AlreadyExistingDockerImage(tag, agentExplanation, isDockerInDocker)
    }

    abstract suspend fun build(): DockerImage

    suspend fun remove() = DockerContainerService.removeImage(tag)
}

private class BuildableDockerImage(
    tag: String,
    agentExplanation: String?,
    isDockerInDocker: Boolean,
    val dockerfilePath: Path,
    val platform: String?,
    private val sshAgent: SSHAgent,
) : DockerImage(tag, agentExplanation, isDockerInDocker) {
    private val logger = LoggerFactory.create(DockerImage::class)

    private fun dockerfileOnDisk(): String = dockerfilePath.resolve("Dockerfile").readText()

    override suspend fun getDockerFileContent(): String = withContext(Dispatchers.IO) { dockerfileOnDisk() }

    override suspend fun build(): DockerImage {
        logger.info { "\uD83D\uDEE0\uFE0F Building docker image $tag from ${dockerfilePath.toAbsolutePath()}" }
        val result = DockerContainerService.runImageBuild(
            contextDirectory = dockerfilePath,
            tag = tag,
            forwardSshAgent = sshAgent.isAvailable(),
            load = true,
            platform = platform,
        )
        if (result.exitCode != 0) {
            throw FailedToBuildDockerImageException(
                "Docker build failed with exit code ${result.exitCode}\nOutput:\n${result.output}"
            )
        }
        logger.info { "✅ Built image: $tag" }
        return this
    }
}

private class BuildableDockerImageFromDockerfileContent(
    tag: String,
    agentExplanation: String?,
    isDockerInDocker: Boolean,
    platform: String?,
    val dockerFileContent: String,
    private val sshAgent: SSHAgent,
    private val copyToDockerfileDir: Path?
) : DockerImage(tag, agentExplanation, isDockerInDocker) {

    // Created on the first build: an image that is only described, never built, needs no directory.
    private val tempDirectory: Path by lazy { Files.createTempDirectory("docker") }

    private val delegate: BuildableDockerImage by lazy { BuildableDockerImage(
        tag = tag,
        isDockerInDocker = isDockerInDocker,
        dockerfilePath = tempDirectory,
        agentExplanation = agentExplanation,
        platform = platform,
        sshAgent = sshAgent
    ) }

    override suspend fun build(): DockerImage {
        val dockerfile = tempDirectory.resolve("Dockerfile")
        dockerfile.writeText(dockerFileContent)
        copyResourcesToTempDir()
        delegate.build()
        dockerfile.deleteIfExists()
        return this
    }

    fun copyResourcesToTempDir() {
        if (copyToDockerfileDir == null) return

        if (!Files.exists(copyToDockerfileDir)) {
            error("$copyToDockerfileDir not found")
        }

        val targetPath = tempDirectory.resolve(copyToDockerfileDir.fileName)
        Files.copy(copyToDockerfileDir, targetPath, StandardCopyOption.REPLACE_EXISTING)

    }

    override suspend fun getDockerFileContent(): String {
        return dockerFileContent
    }
}

private class AlreadyExistingDockerImage(
    tag: String,
    agentExplanation: String?,
    isDockerInDocker: Boolean,
) : DockerImage(tag, agentExplanation, isDockerInDocker) {

    override suspend fun getDockerFileContent(): String {
        return "FROM $tag"
    }

    override suspend fun build(): DockerImage {
        if (!DockerContainerService.imageExists(tag)) {
            throw FailedToBuildDockerImageException(
                "Docker image $tag does not exist and cannot be built without a dockerfile"
            )
        }
        return this
    }
}

