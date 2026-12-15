package org.jetbrains.research.benchmark.assistant.docker.imagesave

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import org.jetbrains.research.benchmark.assistant.util.Const
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.DockerImage
import org.jetbrains.research.benchmark.assistant.docker.registry.DockerRegistryManager

/**
 * Abstraction for saving a prepared project/container state as a Docker image
 * and optionally publishing it to a remote registry.
 *
 * Returns the resulting image URL/tag, or `null` if saving was a no-op. Throws when the image could not
 * be saved, so that a task never gets an image URL that does not exist.
 */
interface ImageSaver {
    /**
     * @param check runs on the committed image before it is published, and returns why it must not be; the image
     * is then removed and [ImageRejectedException] thrown
     * @param changes further `docker commit --change` instructions
     */
    suspend fun save(
        containerId: String,
        taskInstanceID: String,
        containerService: DockerContainerService,
        check: suspend (imageTag: String) -> String? = { null },
        changes: List<String> = emptyList(),
    ): String?
}

class ImageRejectedException(reason: String) : IllegalStateException(reason)

private suspend fun DockerImage.checkedWith(check: suspend (imageTag: String) -> String?): DockerImage {
    check(tag)?.let { reason ->
        remove()
        throw ImageRejectedException(reason)
    }
    return this
}

/** Saves the container state locally by committing it to a Docker image. */
class LocalImageSaver(
    val tag: String
) : ImageSaver {
    override suspend fun save(
        containerId: String,
        taskInstanceID: String,
        containerService: DockerContainerService,
        check: suspend (imageTag: String) -> String?,
        changes: List<String>,
    ): String {
        containerService.commitToImage(containerId, taskInstanceID, tag = tag, entrypoint = Const.Docker.DOCKER_INIT_SCRIPT_PATH, changes = changes)
            .checkedWith(check)
        return "$taskInstanceID:$tag"
    }
}

/** No-op saver that does nothing. Useful when saving is disabled. */
object NoOpImageSaver : ImageSaver {
    override suspend fun save(
        containerId: String,
        taskInstanceID: String,
        containerService: DockerContainerService,
        check: suspend (imageTag: String) -> String?,
        changes: List<String>,
    ): String? = null
}

/**
 * Saves by committing locally and pushing to a remote registry.
 * By default, removes the local image after pushing to keep the environment clean.
 * If configured with both "commit" and "push", it will not remove the image.
 */
class RemoteImageSaver(
    private val dockerRegistryManager: DockerRegistryManager,
    private val removeAfterPush: Boolean = true,
    private val tag: String
) : ImageSaver {
    override suspend fun save(
        containerId: String,
        taskInstanceID: String,
        containerService: DockerContainerService,
        check: suspend (imageTag: String) -> String?,
        changes: List<String>,
    ): String {
        logger.info { "Saving container $containerId to remote registry" }
        val image = containerService.commitToImage(containerId, taskInstanceID, tag = tag, entrypoint = Const.Docker.DOCKER_INIT_SCRIPT_PATH, changes = changes)
            .checkedWith(check)
        val pushResult = dockerRegistryManager.pushDockerImageToRegistry(
            dockerImage = image,
            remoteImageName = taskInstanceID.lowercase(),
            remoteTag = tag,
        )
        pushResult.exceptionOrNull()?.let {
            logger.warning(it) { "Docker image push failed for $taskInstanceID:$tag" }
        }
        if (removeAfterPush) {
            // Remove local image to avoid accumulation
            image.remove()
        }
        return pushResult.getOrThrow()
    }

    companion object {
        private val logger = LoggerFactory.create(RemoteImageSaver::class)
    }
}
