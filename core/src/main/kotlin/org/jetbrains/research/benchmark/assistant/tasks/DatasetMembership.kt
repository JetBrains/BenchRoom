package org.jetbrains.research.benchmark.assistant.tasks

/**
 * Whether the dataset being collected already holds a task, whatever state it is in: a task still
 * waiting for validation counts, so a search run over the same dataset does not queue it twice.
 */
fun interface DatasetMembership {
    suspend fun containsTask(taskInstanceId: String): Boolean
}
