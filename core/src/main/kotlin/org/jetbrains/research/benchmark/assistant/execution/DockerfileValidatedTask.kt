package org.jetbrains.research.benchmark.assistant.execution

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy

/**
 * What the image bake needs: the finished task, with its tests and validated Dockerfile, and whether its image runs
 * Docker in Docker. The bake records the task's outcome with [strategy], the validation strategy the task was accepted
 * under; a task from an input dataset has none. [buildSecrets] are the environment variables its
 * Dockerfile's clone or checkout reads its git credential from, taken from the recorded actions; a task queued from a
 * dataset has none.
 */
@Serializable
class DockerfileValidatedTask(
    val task: SWETask,
    val isDockerInDocker: Boolean,
    val strategy: ValidationStrategy? = null,
    val buildSecrets: List<String> = emptyList(),
) {
    // Slot storage finds an item again by equality, and SWETask has none; a task is in a slot at most once.
    override fun equals(other: Any?) = other is DockerfileValidatedTask && other.task.instanceId == task.instanceId

    override fun hashCode() = task.instanceId.hashCode()
}
