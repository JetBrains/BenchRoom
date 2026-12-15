package org.jetbrains.research.benchmark.assistant.execution

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgent
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgentResult
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationMemoryStorage
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.RejectionReason
import org.jetbrains.research.benchmark.assistant.common.model.domain.ProjectSetupCommands
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ExecutionValidationConfig
import org.jetbrains.research.benchmark.assistant.docker.CommitNotFetchableException
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.GitCredentialMissingException
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.tasks.builder.selectCloneUrl

class ExecutionValidator(
    private val dockerConfig: DockerConfig,
    private val containerService: DockerContainerService,
    private val executionValidationAgent: ExecutionValidationAgent,
    private val executionValidationConfig: ExecutionValidationConfig,
    private val timeout: Duration = executionValidationConfig.executionTimeoutMinutes.minutes,
    private val memory: ExecutionValidationMemoryStorage,
) {

    private val logger = LoggerFactory.create(ExecutionValidator::class)

    private val strategy = executionValidationConfig.validationStrategy

    suspend fun validate(builder: SWETaskBuilder): ExecutionValidationResult {
        builder.selectCloneUrl(executionValidationConfig.cloneMethod)

        val cachedSetupCommands = memory.getProjectSetupCommands(builder.repository.owner, builder.repository.name)

        val repositoryUrl = checkNotNull(builder.repository.url) { missingMessage(builder, "Clone url") }
        val baseCommit = checkNotNull(builder.repository.commit) { missingMessage(builder, "Base commit") }

        logger.info { "Setting up docker container for $repositoryUrl, revision $baseCommit" }
        val container = try {
            containerService.startContainerWithNewProject(
                dockerConfig = dockerConfig,
                repositoryUrl = repositoryUrl,
                commitHash = baseCommit,
            )
        } catch (e: CommitNotFetchableException) {
            // A rejection, not an unexpected failure: the checkout already tried several times.
            logger.warning { e.message ?: "Commit $baseCommit could not be fetched" }
            containerService.removeOwnContainers()
            return ExecutionValidationResult.Rejected(RejectionReason.CommitNotFetchable(e.message.orEmpty()))
        } catch (e: GitCredentialMissingException) {
            // Raised before any container starts, so there is none to remove.
            logger.warning { e.message.orEmpty() }
            return ExecutionValidationResult.Rejected(RejectionReason.GitCredentialMissing(e.message.orEmpty()))
        }

        val agentResult = try {
            withTimeout(timeout) {
                checkNotNull(builder.codeChange.codePatch) { missingMessage(builder, "Code patch") }
                checkNotNull(builder.codeChange.testPatch) { missingMessage(builder, "Test patch") }
                executionValidationAgent.execute(
                    container = container,
                    taskBuilder = builder,
                    setupCommands = cachedSetupCommands,
                )
            }
        } catch (_: TimeoutCancellationException) {
            return ExecutionValidationResult.Rejected(RejectionReason.Timeout)
        } finally {
            logger.info { "Shutting down docker container" }
            containerService.removeOwnContainers()
        }

        rememberSetupCommands(builder, agentResult)

        return when (agentResult) {
            // Acceptance is saved to memory once the task is in the dataset: saving it here would make a rerun skip
            // a task whose Dockerfile failed.
            is ExecutionValidationAgentResult.Accepted -> {
                builder.strategy = strategy
                ExecutionValidationResult.Accepted(
                    ExecutionValidationRuntimeReport(
                        failToPass = agentResult.failToPass,
                        passToPass = agentResult.passToPass,
                        actions = container.actions,
                        baseImage = BaseImage.of(container.baseImage),
                        setupCommands = agentResult.setupCommands,
                    )
                )
            }
            // A rejection is not remembered: the task is validated again whenever it is queued
            is ExecutionValidationAgentResult.Rejected -> ExecutionValidationResult.Rejected(agentResult.reason)
        }
    }

    private suspend fun rememberSetupCommands(builder: SWETaskBuilder, result: ExecutionValidationAgentResult) {
        val commands = result.setupCommands ?: return
        memory.saveProjectSetupCommands(
            ProjectSetupCommands(
                owner = builder.repository.owner,
                repo = builder.repository.name,
                commands = commands,
            )
        )
    }

    private fun missingMessage(taskBuilder: SWETaskBuilder, missingAttribute: String): String =
        "$missingAttribute is not set for task ${taskBuilder.instanceId}"
}
