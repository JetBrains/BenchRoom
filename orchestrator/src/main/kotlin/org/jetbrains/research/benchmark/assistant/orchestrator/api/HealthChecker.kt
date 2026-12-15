package org.jetbrains.research.benchmark.assistant.orchestrator.api

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

sealed class ReadinessResult {
    object Ready : ReadinessResult()
    data class Unavailable(val reason: String) : ReadinessResult()
}

interface HealthChecker {
    suspend fun checkReadiness(): ReadinessResult
}

class DatabaseHealthChecker(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : HealthChecker {
    override suspend fun checkReadiness(): ReadinessResult = withContext(dispatcher) {
        runCatching {
            transaction { exec("SELECT 1") }
        }.fold(
            onSuccess = { ReadinessResult.Ready },
            onFailure = { ReadinessResult.Unavailable("Database is not reachable: ${it.message}") },
        )
    }
}
