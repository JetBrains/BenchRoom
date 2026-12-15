package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository

import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.alias
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNotDistinctFrom
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.Query
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.BuildsTable

/** SQL form of [org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.Build.endedUnfinished]. */
internal fun buildEndedUnfinished(): Op<Boolean> =
    (BuildsTable.status inList listOf(BuildState.CANCELED.name, BuildState.FAILED.name)) or
        ((BuildsTable.status eq BuildState.FINISHED.name) and BuildsTable.errorMessage.isNotNull())

/** Correlated on the enclosing query's [BuildsTable] row: a later build of its run and batch. */
internal fun newerAttemptOfSameBatch(): Query {
    val newer = BuildsTable.alias("newer")
    return newer.select(newer[BuildsTable.id]).where {
        (newer[BuildsTable.pipelineRunId] eq BuildsTable.pipelineRunId) and
            (newer[BuildsTable.validationBatchId] isNotDistinctFrom BuildsTable.validationBatchId) and
            (newer[BuildsTable.createdAt] greater BuildsTable.createdAt)
    }
}
