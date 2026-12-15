package org.jetbrains.research.benchmark.assistant.docker.content

import org.jetbrains.research.benchmark.assistant.agent.micro.docker.DockerContentRepairer
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.action.shellCommands
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidationRuntimeReport
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder

/**
 * Generates a Dockerfile from what happened in the agent's container, validates it in a fresh container, and repairs
 * it when it fails. Docker execution lives in [ContainerValidator], generation in [DockerfileContentGenerator].
 */
interface DockerContentManager {
    suspend fun validate(
        task: SWETaskBuilder,
        report: ExecutionValidationRuntimeReport,
        containerService: DockerContainerService,
    ): ValidatedDockerfile
}

class DockerContentManagerImpl(
    private val validator: ContainerValidator,
    private val generator: DockerfileContentGenerator = DockerfileContentGenerator(),
    private val repairer: DockerContentRepairer,
    private val skipValidation: Boolean = false,
) : DockerContentManager {

    override suspend fun validate(
        task: SWETaskBuilder,
        report: ExecutionValidationRuntimeReport,
        containerService: DockerContainerService,
    ): ValidatedDockerfile {
        val instanceId = task.instanceId
        var latestGenerated = generator.generate(report)
        if (skipValidation) return ValidDockerfile(latestGenerated.dockerFileContent)
        val initialValidated = validator.validate(
            tests = report.tests,
            actions = report.actions,
            containerService = containerService,
            generated = latestGenerated,
            instanceId = instanceId,
        )

        if (initialValidated is ValidDockerfile) return initialValidated
        val invalidated = initialValidated as InvalidDockerfile

        val baseImage = report.baseImage.toDockerImage()
        return repairer.repairLoop(
            initial = invalidated,
            executedCommands = report.actions.shellCommands(),
            regenerate = { initScript ->
                latestGenerated = generator.generate(
                    baseImage = baseImage,
                    actions = report.actions,
                    initScript = initScript,
                )
                latestGenerated.dockerFileContent
            },
            revalidate = { _ ->
                validator.validate(
                    tests = report.tests,
                    actions = report.actions,
                    containerService = containerService,
                    generated = latestGenerated,
                    instanceId = instanceId,
                )
            },
        )
    }
}
