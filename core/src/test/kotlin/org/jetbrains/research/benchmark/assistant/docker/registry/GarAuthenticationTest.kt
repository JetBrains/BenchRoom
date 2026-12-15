package org.jetbrains.research.benchmark.assistant.docker.registry

import com.github.dockerjava.api.model.AuthConfig
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerRegistryCredentialType
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.DockerImage
import org.jetbrains.research.benchmark.assistant.util.DockerRegistryCredentials
import org.jetbrains.research.benchmark.assistant.util.getGarServiceAccountCredentialsOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GarAuthenticationTest {
    private val registry = "example.invalid"
    private val repository = "$registry/project/repository"
    private val auths = mutableListOf<AuthConfig>()
    private val image = mockk<DockerImage>()

    @BeforeEach
    fun setup() {
        mockkStatic(::getGarServiceAccountCredentialsOrNull)
        mockkStatic(::dockerHelperCredentials)
        every { dockerCredentialHelperName(any(), any()) } returns "gcloud"
        mockkObject(DockerContainerService.Companion)
        every { image.tag } returns "local-image:test"
        coEvery { DockerContainerService.pushImage(any(), any(), any(), capture(auths), any()) } returns Unit
    }

    @AfterEach
    fun cleanup() = unmockkAll()

    @Test
    fun `configured service account keeps priority and never calls helper`() = runTest {
        every { getGarServiceAccountCredentialsOrNull() } returns DockerRegistryCredentials("_json_key", "service-account-json")
        val manager = DockerRegistryManager.create(registry, repository, DockerRegistryCredentialType.GAR)
        val result = manager.pushDockerImageToRegistry(image, "task", "test")
        assertEquals("$repository/task:test", result.getOrThrow())
        assertEquals("_json_key", auths.single().username)
        assertEquals("service-account-json", auths.single().password)
        coVerify(exactly = 0) { dockerHelperCredentials(any(), any(), any()) }
        coVerify(exactly = 0) { dockerCredentialHelperName(any(), any()) }
    }


    @Test
    fun `helper credentials are refreshed for every push rather than at manager creation`() = runTest {
        every { getGarServiceAccountCredentialsOrNull() } returns null
        coEvery { dockerHelperCredentials(eq(registry), any(), any()) } returnsMany listOf(
            DockerRegistryCredentials("_dcgcloud_token", "first-token"),
            DockerRegistryCredentials("_dcgcloud_token", "fresh-token"),
        )
        val manager = DockerRegistryManager.create(registry, repository, DockerRegistryCredentialType.GAR)
        coVerify(exactly = 0) { dockerHelperCredentials(any(), any(), any()) }
        repeat(2) { assertTrue(manager.pushDockerImageToRegistry(image, "task-$it", "test").isSuccess) }
        assertEquals(listOf("first-token", "fresh-token"), auths.map { it.password })
        assertTrue(auths.all { it.registryAddress == registry && it.username == "_dcgcloud_token" })
    }

    @Test
    fun `helper failure fails the push without calling Docker`() = runTest {
        every { getGarServiceAccountCredentialsOrNull() } returns null
        coEvery { dockerHelperCredentials(eq(registry), any(), any()) } throws IllegalStateException("Helper login required")
        val result = DockerRegistryManager.create(registry, repository, DockerRegistryCredentialType.GAR)
            .pushDockerImageToRegistry(image, "task", "test")
        assertEquals("Helper login required", result.exceptionOrNull()?.message)
        assertTrue(auths.isEmpty())
    }

    @Test
    fun `missing helper setup fails manager creation instead of the first push`() = runTest {
        every { getGarServiceAccountCredentialsOrNull() } returns null
        every { dockerCredentialHelperName(eq(registry), any()) } throws IllegalArgumentException("No Docker config")
        val error = assertFailsWith<IllegalArgumentException> {
            DockerRegistryManager.create(registry, repository, DockerRegistryCredentialType.GAR)
        }
        assertEquals("No Docker config", error.message)
        coVerify(exactly = 0) { dockerHelperCredentials(any(), any(), any()) }
    }
}
