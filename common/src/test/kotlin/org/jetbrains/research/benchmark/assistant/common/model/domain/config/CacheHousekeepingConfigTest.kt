package org.jetbrains.research.benchmark.assistant.common.model.domain.config

import kotlin.test.Test
import kotlin.test.assertEquals

class CacheHousekeepingConfigTest {

    private fun docker(vararg mounts: MountConfig) = DockerConfig(
        image = DockerImageConfig(dockerfileDirectory = "", dockerImageTag = "image", agentExplanation = null, buildPlatform = null),
        mounts = mounts.toList(),
        postCloneScript = null,
        isDockerInDocker = false,
    )

    private fun housekeeping(vararg targets: CacheTargetConfig) = CacheHousekeepingConfig(enabled = true, targets = targets.toList())

    @Test
    fun `the targets of a volume the preset does not mount are named in one problem`() {
        val config = housekeeping(
            CacheTargetConfig("output-bases", volume = "cache", subdir = "bazel"),
            CacheTargetConfig("disk-cache", volume = "cache", subdir = "disk"),
            CacheTargetConfig("images", docker = DockerDataKind.IMAGES),
        )

        assertEquals(
            listOf("targets output-bases, disk-cache clean the Docker volume cache, which is not one of the preset's volume mounts"),
            config.problems(docker()),
        )
    }

    @Test
    fun `a bind mount of the volume's name does not mount the volume`() {
        val config = housekeeping(CacheTargetConfig("output-bases", volume = "cache"))

        assertEquals(
            listOf("target output-bases cleans the Docker volume cache, which is not one of the preset's volume mounts"),
            config.problems(docker(MountConfig("cache", "/home/agent/.cache", createIfNotExists = false))),
        )
    }

    @Test
    fun `a volume among the volume mounts is fine`() {
        val config = housekeeping(CacheTargetConfig("output-bases", volume = "cache"))

        assertEquals(emptyList(), config.problems(docker(MountConfig("cache", "/home/agent/.cache", createIfNotExists = false, type = MountType.VOLUME))))
    }
}
