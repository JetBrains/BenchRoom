package org.jetbrains.research.benchmark.assistant.quality.gate

import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.action.ContainerAction
import org.jetbrains.research.benchmark.assistant.docker.content.ContainerValidator
import org.jetbrains.research.benchmark.assistant.docker.content.GeneratedDockerfile
import org.jetbrains.research.benchmark.assistant.docker.content.InvalidDockerfile
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutputClassifier
import java.nio.file.Path

/**
 * Validates a software task dynamically by utilizing a Docker-based workflow to test and verify the provided code modifications.
 * This class interacts with a Docker environment to build, deploy, and validate the task through a series of predefined tests and code patches.
 *
 * NOTE: In this gate we are intentionally not using our docker infrastructure to reduce the bias.
 * Also, the used bash files can be used by any one who wants to use our datasets
 */
class CommandBaseDynamicTestValidationGate(
    private val testOutputClassifier: TestOutputClassifier,
    private val validator: ContainerValidator = ContainerValidator(testOutputClassifier)
) : QualityGate {
    override suspend fun checkAndReturnRepairedTask(
        task: SWETask,
        copyToDockerfileDir: Path?
    ): QualityGateResult {

        val actions = listOf(
            ContainerAction.PatchApplication(task.codeChange.codePatch, isTest = false),
            ContainerAction.PatchApplication(task.codeChange.testPatch, isTest = true),
        )

        val generated = GeneratedDockerfile.fromDockerfileString(
            task.repository.environment?.dockerFileContent ?: throw Exception("Docker file is not found")
        )
        val validationResult = validator.validate(
            tests = task.tests,
            actions = actions,
            containerService = DockerContainerService(),
            generated = generated,
            instanceId = task.instanceId
        )
        if (validationResult is InvalidDockerfile) {
            logger.info {
                "REJECTED: ${task.instanceId} dynamic validation is failed:\n ${
                    validationResult.logs.joinToString(
                        "\n"
                    )
                }"
            }
            return QualityGateResult(false, task)
        }

        return QualityGateResult(true, task)
    }
}
