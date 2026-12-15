package org.jetbrains.research.benchmark.assistant.config

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerRegistryConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerRegistryCredentialType
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ImageSavingConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ImageSavingMethod
import org.jetbrains.research.benchmark.assistant.docker.imagesave.LocalImageSaver
import org.jetbrains.research.benchmark.assistant.docker.imagesave.NoOpImageSaver
import org.jetbrains.research.benchmark.assistant.docker.imagesave.RemoteImageSaver
import kotlin.test.Test
import kotlin.test.assertIs

class ImageSaverFactoryTest {

    val dummyRegistryConfig = DockerRegistryConfig(
        registry = "test.registry.com",
        repository = "test.registry.com/repo",
        credentials = DockerRegistryCredentialType.GAR
    )

    @Test
    fun `creates NoOpImageSaver when method is NONE`() {
        val config = ImageSavingConfig(method = ImageSavingMethod.NONE, registryConfig = dummyRegistryConfig, tag = "latest")

        assertIs<NoOpImageSaver>(config.build())
    }

    @Test
    fun `creates LocalImageSaver when method is COMMIT`() {
        val config = ImageSavingConfig(method = ImageSavingMethod.COMMIT, registryConfig = dummyRegistryConfig, tag = "latest")

        assertIs<LocalImageSaver>(config.build())
    }

    @Test
    fun `creates RemoteImageSaver when method is PUSH with registry config`() {
        val config = ImageSavingConfig(
            method = ImageSavingMethod.PUSH,
            registryConfig = dummyRegistryConfig,
            tag = "latest"
        )

        assertIs<RemoteImageSaver>(config.build())
    }

    @Test
    fun `creates RemoteImageSaver when method is COMMIT_AND_PUSH with registry config`() {
        val config = ImageSavingConfig(
            method = ImageSavingMethod.COMMIT_AND_PUSH,
            registryConfig = dummyRegistryConfig,
            tag = "latest"
        )

        assertIs<RemoteImageSaver>(config.build())
    }
}