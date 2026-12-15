package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository

import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.ProjectSetupCommands
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import kotlin.time.Clock
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.ProjectSetupCommandsTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.RepositoriesTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.ValidatedTasksTable

/**
 * Storage for what execution validation remembers across collections, in two tables:
 *
 * - Per task instance and validation strategy ([ValidatedTasksTable]): the results of the latest
 *   acceptance. Written together with the collection's task, see [TaskInstanceRepository.recordValidationOutcome].
 * - Per repository ([ProjectSetupCommandsTable]): the reusable setup commands, upserted by the
 *   `owner/repo` identifier (the [RepositoriesTable] key). The latest write overwrites the previous
 *   one for that repo.
 */
class ExecutionValidationMemoryRepository(dispatcher: CoroutineDispatcher) : DatabaseRepository(dispatcher) {

    suspend fun findValidatedTask(
        taskInstanceId: String,
        validationStrategy: ValidationStrategy,
    ): ExecutionValidationMemoryStatus.Accepted? = dbQuery {
        selectValidatedTasks(listOf(taskInstanceId), validationStrategy).singleOrNull()
    }

    suspend fun getProjectSetupCommands(owner: String, repo: String): Map<String, List<String>>? = dbQuery {
        ProjectSetupCommandsTable.selectAll()
            .where { ProjectSetupCommandsTable.repo eq repoKey(owner, repo) }
            .singleOrNull()
            ?.get(ProjectSetupCommandsTable.setupCommands)
    }

    suspend fun saveProjectSetupCommands(commands: ProjectSetupCommands) = dbQuery {
        val now = Clock.System.now()
        val repoKey = repoKey(commands.owner, commands.repo)
        val existing = ProjectSetupCommandsTable.selectAll()
            .where { ProjectSetupCommandsTable.repo eq repoKey }
            .singleOrNull()

        if (existing == null) {
            ProjectSetupCommandsTable.insert {
                it[repo] = repoKey
                it[setupCommands] = commands.commands
                it[createdAt] = now
                it[updatedAt] = now
            }
        } else {
            ProjectSetupCommandsTable.update(
                { ProjectSetupCommandsTable.repo eq repoKey }
            ) {
                it[setupCommands] = commands.commands
                it[updatedAt] = now
            }
        }
    }

    /** The [RepositoriesTable] key (`owner/repo`) that [ProjectSetupCommandsTable] references. */
    private fun repoKey(owner: String, repo: String): String = "$owner/$repo"
}
