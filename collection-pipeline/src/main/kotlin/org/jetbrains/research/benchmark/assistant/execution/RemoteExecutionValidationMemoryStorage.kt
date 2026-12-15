package org.jetbrains.research.benchmark.assistant.execution

import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationMemoryStorage
import org.jetbrains.research.benchmark.assistant.common.model.domain.ProjectSetupCommands
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.orchestrator.client.OrchestratorHttpClient

/**
 * Replaces [org.jetbrains.research.benchmark.assistant.agent.micro.execution.FileSystemExecutionValidationMemoryStorage]
 * when the pipeline runs against an orchestrator (i.e. a pipeline run id is known).
 *
 * Only the setup commands are kept on the orchestrator through this storage. Outcomes are the
 * orchestrator's own business there: it reuses an earlier acceptance before a task reaches a worker,
 * and keeps an acceptance from the outcome the worker completes the task with. So this storage
 * remembers no outcome, and hands none out.
 */
class RemoteExecutionValidationMemoryStorage(
    private val orchestratorClient: OrchestratorHttpClient,
) : ExecutionValidationMemoryStorage {

    override suspend fun getStatus(taskInstanceId: String, validationStrategy: ValidationStrategy): ExecutionValidationMemoryStatus? = null

    override suspend fun saveStatus(status: ExecutionValidationMemoryStatus) {}

    override suspend fun getProjectSetupCommands(owner: String, repo: String): Map<String, List<String>>? =
        orchestratorClient.getProjectSetupCommands(owner, repo)

    override suspend fun saveProjectSetupCommands(commands: ProjectSetupCommands) {
        orchestratorClient.saveProjectSetupCommands(commands)
    }
}
