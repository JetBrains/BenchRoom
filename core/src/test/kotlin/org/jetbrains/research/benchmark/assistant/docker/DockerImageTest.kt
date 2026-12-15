package org.jetbrains.research.benchmark.assistant.docker

import com.github.dockerjava.api.DockerClient
import com.github.dockerjava.core.DockerClientBuilder
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.DOCKER_TEST_TIMEOUT
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import java.nio.file.Paths
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@Tag("docker")
class DockerImageTest {

    private val dockerClient: DockerClient = DockerClientBuilder.getInstance().build()

    @Test
    fun `image built with native platform if no platform is provided`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val imageTag = "benchmark-agent-deletable-native-platform-test:latest"
        val image = DockerImage.fromScratch(imageTag)
        image.remove()
        image.build()
        val inspect = dockerClient.inspectImageCmd(imageTag).exec()
        assertEquals(getNativeArchitecture(), inspect.arch)
    }

    @Test
    fun `image is built with specified platform`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val imageTag = "benchmark-agent-deletable-specified-platform-test:latest"
        val image = DockerImage.fromScratch(
            tag = imageTag,
            platform = "linux/amd64"
        )
        image.remove()
        image.build()
        val inspect = dockerClient.inspectImageCmd(imageTag).exec()
        assertEquals("amd64", inspect.arch)
    }

    @Test
    fun `image building throws exception if invalid dockerfile path is given`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val invalidImage = DockerImage.fromDockerfile(
            tag = "benchmark-agent-invalid-dockerfile-test:latest",
            dockerfilePath = Paths.get("invalidPath"),
        )
        invalidImage.remove()

        assertThrows<FailedToBuildDockerImageException> {
            invalidImage.build()
        }
    }

    @Test
    fun `removing image twice results in no image remaining`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val tag = "benchmark-agent-test-image-removal-twice:latest"
        val image = DockerImage.fromScratch(tag)
        image.remove()
        image.remove()

        assertImageIsRemoved(tag)
    }

    @Test
    fun `building and removing image results in no image remaining`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val tag = "benchmark-agent-test-image-building-and-removal:latest"

        val image = DockerImage.fromScratch(tag)
        image.build()
        image.remove()

        assertImageIsRemoved(tag)
    }

    @Test
    fun `image built from dockerfile content properly`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val imageTag = "benchmark-agent-from-dockerfile-content:latest"
        val image = DockerImage.fromDockerfileContent(
            tag = imageTag,
            dockerfileContent = "FROM scratch\nLABEL test.verification=\"dockerfile-content-test\"\n\n",
        )
        image.remove()
        image.build()
        val inspect = dockerClient.inspectImageCmd(imageTag).exec()
        assertEquals("dockerfile-content-test", inspect.config!!.labels!!["test.verification"])
    }

    @Test
    fun `image built from dockerfile path properly`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val imageTag = "benchmark-agent-from-dockerfile:latest"
        val image = DockerImage.fromDockerfile(
            tag = imageTag,
            dockerfilePath = Paths.get(javaClass.getResource("/dockerfiles/scratch")!!.path),
        )
        image.remove()
        image.build()
        val inspect = dockerClient.inspectImageCmd(imageTag).exec()
        assertEquals("dockerfile-test", inspect.config!!.labels!!["test.verification"])
    }

    @Test
    fun `image building from tag that does not exist throws exception`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val imageTag = "benchmark-agent-from-nonexistent-tag:latest"
        val image = DockerImage.fromTag(imageTag)

        assertThrows<FailedToBuildDockerImageException> {
            image.build()
        }
    }

    @Test
    fun `image building from tag throws no exception if image already exists`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val imageTag = "benchmark-agent-from-tag:latest"
        val originalImage = DockerImage.fromScratch(imageTag)
        originalImage.remove()
        originalImage.build()
        val image = DockerImage.fromTag(imageTag)

        assertDoesNotThrow { image.build() }
    }

    @Test
    fun `image building from tag can be removed`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val imageTag = "benchmark-agent-from-tag:latest"
        val originalImage = DockerImage.fromScratch(imageTag)
        originalImage.remove()
        originalImage.build()

        val image = DockerImage.fromTag(imageTag)

        image.remove()
        assertImageIsRemoved(imageTag)
    }

    @Test
    fun `files are copied to dockerfile dir correctly`() = runTest {
        val imageTag = "benchmark-agent-copy-files:latest"
        val dockerFileContent = """
            FROM debian:bookworm-slim
            
            COPY test.txt test.txt
            RUN cat test.txt
        """.trimIndent()
        val testFilePath = Paths.get(javaClass.getResource("/dockerfiles/copying/test.txt")!!.path)
        val image = DockerImage.fromDockerfileContent(imageTag, dockerFileContent, copyToDockerfileDir = testFilePath)

        image.remove()

        assertDoesNotThrow { image.build() }
    }

    fun assertImageIsRemoved(imageTag: String) {
        val allImages = dockerClient.listImagesCmd().exec()
        val exists = allImages.any {
            image -> image.repoTags.contains(imageTag)
        }
        assertFalse(exists, "Image with tag $imageTag should be removed")
    }

    private fun getNativeArchitecture(): String {
        val hostArch = System.getProperty("os.arch")       // e.g., "amd64", "aarch64"

        val normalizedArch = when (hostArch) {
            "amd64", "x86_64" -> "amd64"
            "aarch64", "arm64" -> "arm64"
            else -> hostArch
        }

        return normalizedArch
    }
}