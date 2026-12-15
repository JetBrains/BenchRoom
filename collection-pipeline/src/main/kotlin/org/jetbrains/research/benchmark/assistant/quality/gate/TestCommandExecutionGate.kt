package org.jetbrains.research.benchmark.assistant.quality.gate

import java.nio.file.Path
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.docker.DockerImage
import org.jetbrains.research.benchmark.assistant.tools.CommandResult
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutput
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutputClassifier

class TestCommandExecutionGate(
    private val containerService: DockerContainerService,
    private val testOutputClassifier: TestOutputClassifier
) : QualityGate {

    override suspend fun checkAndReturnRepairedTask(
        task: SWETask,
        copyToDockerfileDir: Path?
    ): QualityGateResult {
        val image = createDockerImage(task, copyToDockerfileDir)

        val container = runCatching { containerService.createAndStartContainer(image) }.getOrElse {
            logger.info { "REJECTED: ${task.instanceId} has unbuildable dockerfile" }
            return QualityGateResult(false, task)
        }

        val isSatisfied = validateTaskInContainer(container, task)

        val info = if (isSatisfied) "ACCEPTED: ${task.instanceId} test commands work"
        else "REJECTED: ${task.instanceId} problematic tests"

        logger.info { info }

        image.remove()
        return QualityGateResult(isSatisfied, task)
    }


    private fun createDockerImage(
        task: SWETask,
        copyToDockerfileDir: Path?
    ): DockerImage {
        val image = DockerImage.fromDockerfileContent(
            "test_command_execution_gate-${task.instanceId.lowercase()}:latest",
            task.repository.environment!!.dockerFileContent,
            copyToDockerfileDir = copyToDockerfileDir,
        )
        return image
    }

    private suspend fun validateTaskInContainer(
        container: DockerContainer,
        task: SWETask
    ): Boolean {
        container.applyPatch(task.codeChange.testPatch)

        if (!container.runFailToPass(task).allFailing()) return false
        if (!container.runPassToPass(task).allPassing()) return false

        container.applyPatch(task.codeChange.codePatch)

        if (!container.runFailToPass(task).allPassing()) return false
        if (!container.runPassToPass(task).allPassing()) return false

        return true
    }

    private suspend fun DockerContainer.runFailToPass(task: SWETask): List<CommandResult> =
        task.tests.failToPass.map { this.run(it.executionCommand!!) }

    private suspend fun DockerContainer.runPassToPass(task: SWETask): List<CommandResult> =
        task.tests.passToPass.map { this.run(it.executionCommand!!) }

    private suspend fun List<CommandResult>.allFailing(): Boolean = this.all {
        testOutputClassifier.classify(it.output) == TestOutput.FAILING
    }

    private suspend fun List<CommandResult>.allPassing(): Boolean = this.all {
        testOutputClassifier.classify(it.output) == TestOutput.PASSING
    }

}
