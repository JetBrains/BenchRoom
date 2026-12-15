package org.jetbrains.research.benchmark.assistant.orchestrator.client

import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskInstance

/**
 * Outcome of an attempt to claim the next PENDING task from the orchestrator.
 *
 * Distinguishing [NoPendingTasks] from [TransientError] is what lets workers stop
 * only when the orchestrator explicitly says "no work left", instead of silently
 * halting on a network blip or 5xx response.
 */
sealed interface ClaimResult {
    data class Claimed(val task: TaskInstance) : ClaimResult
    data object NoPendingTasks : ClaimResult
    data class TransientError(val message: String, val cause: Throwable? = null) : ClaimResult
}
