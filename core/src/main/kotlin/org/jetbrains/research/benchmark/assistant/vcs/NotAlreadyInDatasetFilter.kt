package org.jetbrains.research.benchmark.assistant.vcs

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import org.jetbrains.research.benchmark.assistant.tasks.DatasetMembership

/**
 * Drops a code change whose task the dataset already holds. [taskInstanceIdOf] derives the id the
 * change's task would be stored under, since no task exists for it yet.
 */
class NotAlreadyInDatasetFilter<T>(
    private val dataset: DatasetMembership,
    private val taskInstanceIdOf: (T) -> String,
) : SearchFilter<T>() {

    private val logger = LoggerFactory.create(NotAlreadyInDatasetFilter::class)

    override suspend fun validate(item: T): Boolean {
        val taskInstanceId = taskInstanceIdOf(item)
        if (dataset.containsTask(taskInstanceId)) {
            logger.debug { "$taskInstanceId is already in the dataset" }
            return false
        }
        return true
    }
}
