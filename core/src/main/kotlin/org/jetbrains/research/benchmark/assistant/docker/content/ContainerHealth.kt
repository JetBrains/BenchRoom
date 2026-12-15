package org.jetbrains.research.benchmark.assistant.docker.content

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.util.createFileLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.times

private val logger = LoggerFactory.createFileLogger()

/**
 * Waits until the image's health check passes, which the init script signals once its setup commands
 * have run.
 *
 * @return `null` when the container is healthy, otherwise why it is not
 */
internal suspend fun awaitHealthy(container: DockerContainer): String? {
    val containerID = container.id
    logger.info { "Waiting for container $containerID to become healthy..." }
    val maxRetries = 60
    val pollInterval = 30.seconds
    for (attempt in 0 until maxRetries) {
        val healthStatus = container.healthStatus()
        if (healthStatus == "healthy") {
            logger.info { "Container $containerID is healthy!" }
            return null
        }

        if (healthStatus == "unhealthy") {
            val containerLogs = container.logs(tail = 50).trim()
            logger.error { "Container $containerID is unhealthy. Last logs:\n$containerLogs" }
            return "Container is unhealthy. Last 50 log lines:\n$containerLogs"
        }

        logger.info { "Container health status: $healthStatus (time passed ${attempt * pollInterval})" }
        withContext(Dispatchers.IO) { delay(pollInterval.inWholeMilliseconds.milliseconds) }
    }
    logger.error { "Container $containerID did not become healthy after $maxRetries attempts" }
    return "Container did not become healthy after ${maxRetries * pollInterval}."
}
