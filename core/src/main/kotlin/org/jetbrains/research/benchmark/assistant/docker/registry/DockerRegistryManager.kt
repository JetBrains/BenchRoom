package org.jetbrains.research.benchmark.assistant.docker.registry

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import com.github.dockerjava.api.model.AuthConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerRegistryCredentialType
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.DockerImage
import org.jetbrains.research.benchmark.assistant.util.getGarServiceAccountCredentialsOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes



class DockerRegistryManager private constructor(
    private val repositoryAddress: String,
    private val uploadTimeout: Duration = 120.minutes,
    private val authConfigProvider: suspend () -> AuthConfig,
) {
    constructor(
        username: String,
        password: String,
        registryAddress: String,
        repositoryAddress: String,
        uploadTimeout: Duration = 120.minutes,
    ) : this(repositoryAddress, uploadTimeout, {
        AuthConfig().withUsername(username).withPassword(password).withRegistryAddress(registryAddress)
    })

    suspend fun pushDockerImageToRegistry(
        dockerImage: DockerImage,
        remoteImageName: String,
        remoteTag: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        val imageNameWithRepository = "$repositoryAddress/$remoteImageName"
        val remoteRef = "$imageNameWithRepository:$remoteTag"

        runCatching {
            DockerContainerService.pushImage(
                localTag = dockerImage.tag,
                repository = imageNameWithRepository,
                remoteTag = remoteTag,
                authConfig = authConfigProvider(),
                timeout = uploadTimeout,
            )
            remoteRef
        }.also { result ->
            val exception = result.exceptionOrNull()
            if (exception != null) {
                logger.warning(exception) { "Failed to push docker image: $remoteRef" }
            }
        }
    }

    companion object {
        private val logger = LoggerFactory.create(DockerRegistryManager::class)

        fun create(registry: String, repository: String, credentialType: DockerRegistryCredentialType): DockerRegistryManager {
            val credentials = when(credentialType) {
                DockerRegistryCredentialType.GAR -> getGarServiceAccountCredentialsOrNull()
            }
            if (credentials == null) {
                // Fail at startup rather than at the first push, which can follow hours of baking.
                dockerCredentialHelperName(registry)
                return DockerRegistryManager(repositoryAddress = repository) {
                    // Resolve immediately before every push: a validation may take longer than a gcloud token lives.
                    val helperCredentials = dockerHelperCredentials(registry)
                    AuthConfig().withUsername(helperCredentials.username).withPassword(helperCredentials.password)
                        .withRegistryAddress(registry)
                }
            }
            return DockerRegistryManager(
                username = credentials.username,
                password = credentials.password,
                registryAddress = registry,
                repositoryAddress = repository,
            )
        }
    }
}
