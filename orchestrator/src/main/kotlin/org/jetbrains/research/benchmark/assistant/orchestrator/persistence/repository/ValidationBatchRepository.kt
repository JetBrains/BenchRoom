package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository

import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.runWithin
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.ValidationBatchesTable

class ValidationBatchRepository(dispatcher: CoroutineDispatcher) : DatabaseRepository(dispatcher) {

    suspend fun deleteAll(ids: List<String>, scope: OwnerScope) = dbQuery {
        ValidationBatchesTable.deleteWhere {
            (ValidationBatchesTable.id inList ids) and runWithin(ValidationBatchesTable.pipelineRunId, scope)
        }
    }
}
