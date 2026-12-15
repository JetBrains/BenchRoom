package org.jetbrains.research.benchmark.assistant.execution

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.RejectionReason
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.docker.DockerImage
import org.jetbrains.research.benchmark.assistant.docker.action.ContainerAction

sealed interface ExecutionValidationResult {
    data class Accepted(val report: ExecutionValidationRuntimeReport) : ExecutionValidationResult
    data class Rejected(val reason: RejectionReason) : ExecutionValidationResult
}

/**
 * What happened in the container the agent accepted the task in. It holds no Dockerfile, so that a Dockerfile can
 * be generated from it again when the generator changes.
 *
 * @property actions what was done in the container, in order; the Dockerfile repeats them
 * @property baseImage the image the container started from
 * @property setupCommands the setup commands the agent reported
 */
@Serializable
data class ExecutionValidationRuntimeReport(
    val failToPass: List<TestSuite>,
    val passToPass: List<TestSuite>,
    val actions: List<ContainerAction>,
    val baseImage: BaseImage,
    val setupCommands: Map<String, List<String>>,
) {
    val tests: SWETask.Tests
        get() = SWETask.Tests(failToPass = failToPass, passToPass = passToPass)
}

/** A serializable copy of the parts of a [DockerImage] that Dockerfile generation reads. */
@Serializable
data class BaseImage(val tag: String, val dockerfileContent: String, val isDockerInDocker: Boolean) {

    fun toDockerImage(): DockerImage =
        DockerImage.fromDockerfileContent(tag, dockerfileContent, isDockerInDocker = isDockerInDocker)

    companion object {
        suspend fun of(image: DockerImage) = BaseImage(image.tag, image.getDockerFileContent(), image.isDockerInDocker)
    }
}
