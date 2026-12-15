package org.jetbrains.research.benchmark.assistant.config

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ImageSavingConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ImageSavingMethod
import org.jetbrains.research.benchmark.assistant.docker.imagesave.ImageSaver
import org.jetbrains.research.benchmark.assistant.docker.imagesave.LocalImageSaver
import org.jetbrains.research.benchmark.assistant.docker.imagesave.NoOpImageSaver
import org.jetbrains.research.benchmark.assistant.docker.imagesave.RemoteImageSaver
import org.jetbrains.research.benchmark.assistant.docker.registry.DockerRegistryManager

fun ImageSavingConfig.build(): ImageSaver {
    return when (method) {
        ImageSavingMethod.NONE -> NoOpImageSaver
        ImageSavingMethod.COMMIT -> LocalImageSaver(tag = tag)
        ImageSavingMethod.PUSH, ImageSavingMethod.COMMIT_AND_PUSH -> {
            val dockerRegistryManager = DockerRegistryManager.create(
                registry = registryConfig.registry,
                repository = registryConfig.repository,
                credentialType = registryConfig.credentials
            )
            RemoteImageSaver(
                dockerRegistryManager = dockerRegistryManager,
                removeAfterPush = method == ImageSavingMethod.PUSH,
                tag = tag
            )
        }
    }
}
