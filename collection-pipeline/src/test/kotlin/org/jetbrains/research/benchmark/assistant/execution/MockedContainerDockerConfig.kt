package org.jetbrains.research.benchmark.assistant.execution

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CloneMethod
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerImageConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerRegistryConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerRegistryCredentialType
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ExecutionValidationConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ImageSavingConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy

/** The agent's Docker config for tests whose container service is a mock, which never builds the image. */
internal val mockedContainerDockerConfig = DockerConfig(
    image = DockerImageConfig(dockerfileDirectory = "", dockerImageTag = "base:latest", agentExplanation = null, buildPlatform = null),
    mounts = emptyList(),
    postCloneScript = null,
    isDockerInDocker = false,
)

/** [ExecutionValidator] reads only the clone method and the strategy; nothing saves an image. */
internal fun mockedExecutionValidationConfig(validationStrategy: ValidationStrategy = ValidationStrategy.SWE_BENCH) =
    ExecutionValidationConfig(
        cloneMethod = CloneMethod.HTTP,
        validationStrategy = validationStrategy,
        imageSaver = ImageSavingConfig(
            registryConfig = DockerRegistryConfig("registry", "repository", DockerRegistryCredentialType.GAR),
            tag = "tag",
        ),
        maxRepairAttempts = 1,
    )
