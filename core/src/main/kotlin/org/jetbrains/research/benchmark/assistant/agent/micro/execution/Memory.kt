package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.ProjectSetupCommands
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy

/**
 * Persists what we remember about previous execution-validation attempts, across two axes:
 *
 * - Per task instance and [ValidationStrategy]: the latest [ExecutionValidationMemoryStatus.Accepted]
 *   with the results it produced. Only successes are remembered, and only they stand in for validating
 *   the task again: a later acceptance replaces the one before, and a rejection is never saved.
 * - Per `(owner, repo)`: the setup commands that got the environment working, so every task in a
 *   repo can reuse them as a hint instead of rediscovering setup from scratch. The latest accepted
 *   attempt overwrites the stored commands, which lets the cache self-heal when a hint stops working.
 */
interface ExecutionValidationMemoryStorage {
    suspend fun getStatus(taskInstanceId: String, validationStrategy: ValidationStrategy): ExecutionValidationMemoryStatus?

    suspend fun saveStatus(status: ExecutionValidationMemoryStatus)

    suspend fun getProjectSetupCommands(owner: String, repo: String): Map<String, List<String>>?

    suspend fun saveProjectSetupCommands(commands: ProjectSetupCommands)
}

class InMemoryValidationMemory : ExecutionValidationMemoryStorage {
    private val statuses = mutableMapOf<Pair<String, ValidationStrategy>, ExecutionValidationMemoryStatus>()
    private val setupCommandsByRepo = mutableMapOf<Pair<String, String>, Map<String, List<String>>>()

    override suspend fun getStatus(taskInstanceId: String, validationStrategy: ValidationStrategy): ExecutionValidationMemoryStatus? =
        statuses[taskInstanceId to validationStrategy]

    override suspend fun saveStatus(status: ExecutionValidationMemoryStatus) {
        if (status !is ExecutionValidationMemoryStatus.Accepted) return
        statuses[status.taskInstanceId to status.validationStrategy] = status
    }

    override suspend fun getProjectSetupCommands(owner: String, repo: String): Map<String, List<String>>? =
        setupCommandsByRepo[owner to repo]

    override suspend fun saveProjectSetupCommands(commands: ProjectSetupCommands) {
        setupCommandsByRepo[commands.owner to commands.repo] = commands.commands
    }
}
