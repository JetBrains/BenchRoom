package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.upsert
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.PostCloneScript
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.ValidatedTasksTable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.time.Instant

// Statements on ValidatedTasksTable that run inside the caller's transaction, so recording an outcome
// can write the shared copy together with the collection's task.

/** [report] is the task's execution validation report, null when there is none to keep. */
internal fun upsertValidatedTask(accepted: ExecutionValidationMemoryStatus.Accepted, report: JsonElement?, now: Instant) {
    val parts = report?.let(::reportParts)
    ValidatedTasksTable.upsert(onUpdateExclude = listOf(ValidatedTasksTable.createdAt)) {
        it[taskInstanceId] = accepted.taskInstanceId
        it[validationStrategy] = accepted.validationStrategy.name
        it[failToPassTestSuitesJson] = accepted.tests.failToPass
        it[passToPassTestSuitesJson] = accepted.tests.passToPass
        it[dockerFileContent] = accepted.environment.dockerFileContent
        it[imageUrl] = accepted.environment.imageUrl
        it[postCloneScript] = accepted.environment.postCloneScript?.content
        it[postCloneScriptName] = accepted.environment.postCloneScript?.name
        it[actions] = parts?.actions
        it[baseImage] = parts?.baseImage
        it[setupCommands] = parts?.setupCommands
        it[createdAt] = now
        it[updatedAt] = now
    }
}

internal fun selectValidatedTasks(
    taskInstanceIds: List<String>,
    validationStrategy: ValidationStrategy,
): List<ExecutionValidationMemoryStatus.Accepted> = selectSharedAcceptances(taskInstanceIds, validationStrategy).map { it.accepted }

/** An acceptance as it is shared, with the report of the validation that made it. */
internal data class SharedAcceptance(val accepted: ExecutionValidationMemoryStatus.Accepted, val report: JsonElement?)

internal fun selectSharedAcceptances(taskInstanceIds: List<String>, validationStrategy: ValidationStrategy): List<SharedAcceptance> =
    ValidatedTasksTable.selectAll()
        .where {
            (ValidatedTasksTable.taskInstanceId inList taskInstanceIds) and
                    (ValidatedTasksTable.validationStrategy eq validationStrategy.name)
        }
        .map { row ->
            val accepted = row.toValidatedTask()
            SharedAcceptance(accepted, row.report(accepted.tests))
        }

/**
 * The execution validation report as the pipeline writes it (`ExecutionValidationRuntimeReport`), which the
 * orchestrator only splits into the columns of [ValidatedTasksTable] and puts back together.
 */
@Serializable
private data class StoredReport(
    val failToPass: List<TestSuite>,
    val passToPass: List<TestSuite>,
    val actions: List<JsonElement>,
    val baseImage: JsonElement,
    val setupCommands: Map<String, List<String>>,
)

// Like the pipeline's report JSON, so a rebuilt report reads as the one it was split from.
private val reportJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }

/**
 * Null for a report not in the pipeline's shape. The acceptance is still shared then, only without the parts, so
 * that a broken report fails no acceptance: a run that needs an image validates the task again instead.
 */
private fun reportParts(report: JsonElement): StoredReport? =
    try {
        reportJson.decodeFromJsonElement(StoredReport.serializer(), report)
    } catch (_: IllegalArgumentException) {
        null
    }

private fun ResultRow.report(tests: SWETask.Tests): JsonElement? {
    val actions = this[ValidatedTasksTable.actions] ?: return null
    val baseImage = this[ValidatedTasksTable.baseImage] ?: return null
    val setupCommands = this[ValidatedTasksTable.setupCommands] ?: return null
    val report = StoredReport(tests.failToPass, tests.passToPass, actions, baseImage, setupCommands)
    return reportJson.encodeToJsonElement(StoredReport.serializer(), report)
}

private fun ResultRow.toValidatedTask() = ExecutionValidationMemoryStatus.Accepted(
    taskInstanceId = this[ValidatedTasksTable.taskInstanceId],
    validationStrategy = ValidationStrategy.valueOf(this[ValidatedTasksTable.validationStrategy]),
    tests = SWETask.Tests(
        failToPass = this[ValidatedTasksTable.failToPassTestSuitesJson],
        passToPass = this[ValidatedTasksTable.passToPassTestSuitesJson],
    ),
    environment = Environment(
        dockerFileContent = this[ValidatedTasksTable.dockerFileContent],
        imageUrl = this[ValidatedTasksTable.imageUrl],
        postCloneScript = this[ValidatedTasksTable.postCloneScript]?.let { content ->
            PostCloneScript(name = this[ValidatedTasksTable.postCloneScriptName] ?: "", content = content)
        },
    ),
)
