package org.jetbrains.research.benchmark.assistant.orchestrator.persistence

import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.inSubQuery
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.PipelineRunsTable

/** The WHERE fragment restricting [ownerColumn] to the scope. Runs go through [runOwnedWithin] instead. */
fun ownedWithin(ownerColumn: Column<String>, scope: OwnerScope): Op<Boolean> = when (scope) {
    OwnerScope.All -> Op.TRUE
    is OwnerScope.Owners -> ownerColumn inList scope.ownerIds
}

/** The WHERE fragment restricting pipeline runs to those the scope may see. */
fun runOwnedWithin(scope: OwnerScope): Op<Boolean> = when (scope) {
    OwnerScope.All -> Op.TRUE
    is OwnerScope.Owners -> PipelineRunsTable.ownerId inList scope.runOwnerIds
}

/**
 * The WHERE fragment restricting [runIdColumn] to runs within the scope, for rows (builds, batches)
 * that belong to whoever started their run. A subquery, not a join, so it also works in UPDATE and
 * DELETE statements.
 */
fun runWithin(runIdColumn: Column<String>, scope: OwnerScope): Op<Boolean> = when (scope) {
    OwnerScope.All -> Op.TRUE
    is OwnerScope.Owners -> runIdColumn inSubQuery
        PipelineRunsTable.select(PipelineRunsTable.id).where { runOwnedWithin(scope) }
}
