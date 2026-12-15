package org.jetbrains.research.benchmark.assistant.docker

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MountConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MountType
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DockerMountBuilderTest {

    private val pathInContainer = "/path/in/container"

    private val relativeTestPath = Path.of("testDirectory")

    @Test
    fun `builds mounts properly if it exists`(@TempDir tempDir: Path) = runTest {
        val machinePath = tempDir.resolve("directory").createDirectories()
        val config = listOf(
            MountConfig(machinePath.toString(), pathInContainer, false)
        )

        val mountMap = DockerMountBuilder.buildMounts(config)

        assertEquals(mapOf(machinePath.toString() to pathInContainer), mountMap)
    }

    @Test
    fun `does not include mount if it does not exist and createIfNotExists is false`(@TempDir tempDir: Path) = runTest {
        val machinePath = tempDir.resolve("directory")
        val config = listOf(
            MountConfig(machinePath.toString(), pathInContainer, false)
        )

        val mountMap = DockerMountBuilder.buildMounts(config)

        assertEquals(emptyMap(), mountMap)
    }

    @Test
    fun `does not include mount if it does not exist and createIfNotExists is false for relative path`() = runTest {
        val machinePath = Path.of("non-existent-directory")
        val config = listOf(
            MountConfig(machinePath.toString(), pathInContainer, false)
        )

        val mountMap = DockerMountBuilder.buildMounts(config)

        assertEquals(emptyMap(), mountMap)
    }


    @Test
    fun `creates mount if it does not exist and createIfNotExists is true`(@TempDir tempDir: Path) = runTest {
        val machinePath = tempDir.resolve("directory")
        val config = listOf(
            MountConfig(machinePath.toString(), pathInContainer, true)
        )

        val mountMap = DockerMountBuilder.buildMounts(config)

        assertEquals(mapOf(machinePath.toString() to pathInContainer), mountMap)
    }

    @Test
    fun `subsitutes ~ with user home`() = runTest {
        val machinePath = Path.of("~")
        val userHome = System.getProperty("user.home")
        val config = listOf(
            MountConfig(machinePath.toString(), pathInContainer, false)
        )

        val mountMap = DockerMountBuilder.buildMounts(config)

        assertEquals(mapOf(userHome to pathInContainer), mountMap)
    }

    @Test
    fun `turns relative paths into absolute paths`() = runTest {
        relativeTestPath.createDirectories()
        val config = listOf(
            MountConfig(relativeTestPath.toString(), pathInContainer, false)
        )

        val mountMap = DockerMountBuilder.buildMounts(config)

        assertEquals(mapOf(relativeTestPath.toAbsolutePath().toString() to pathInContainer), mountMap)
    }

    @Test
    fun `passes a volume name through unchanged, even if no such path exists`() = runTest {
        val config = listOf(
            MountConfig("sample-bazel-cache", pathInContainer, createIfNotExists = false, type = MountType.VOLUME)
        )

        val mountMap = DockerMountBuilder.buildMounts(config)

        assertEquals(mapOf("sample-bazel-cache" to pathInContainer), mountMap)
    }

    @Test
    fun `rejects a path as volume name`() = runTest {
        val config = listOf(
            MountConfig("~/.cache/bazel", pathInContainer, createIfNotExists = false, type = MountType.VOLUME)
        )

        assertFailsWith<IllegalArgumentException> { DockerMountBuilder.buildMounts(config) }
    }

    @Test
    fun `mount type defaults to bind and parses volume`() {
        val bind = Json.decodeFromString<MountConfig>(
            """{"machine_path": "~/x", "container_path": "/x", "create_if_not_exists": true}"""
        )
        val volume = Json.decodeFromString<MountConfig>(
            """{"machine_path": "x", "container_path": "/x", "create_if_not_exists": false, "type": "volume"}"""
        )

        assertEquals(MountType.BIND, bind.type)
        assertEquals(MountType.VOLUME, volume.type)
    }

    @AfterEach
    fun tearDown() {
        relativeTestPath.deleteIfExists()
    }

}
