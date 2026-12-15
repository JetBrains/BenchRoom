package org.jetbrains.research.benchmark.assistant.orchestrator.service

import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.BuildRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.BuildTransition
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.TaskInstanceRepository
import org.slf4j.LoggerFactory

/**
 * The single place a build's state changes, whoever reports it: the pipeline worker, a TeamCity
 * webhook, the TeamCity poll or a stop from the UI.
 */
class BuildStateTracker(
    private val buildRepo: BuildRepository,
    private val taskRepo: TaskInstanceRepository,
) {
    private val logger = LoggerFactory.getLogger(BuildStateTracker::class.java)

    /**
     * Records [state] and, once the build has ended, returns the tasks it still held to PENDING.
     *
     * The reset happens on every ending, a successful one included: a build that is over cannot be
     * validating anything any more, and a task left RUNNING is never claimed again. This also runs
     * when the build had ended already, so a late report still frees tasks a worker claimed after
     * the stop reached BenchRoom.
     *
     * A successful build also gives up the PENDING tasks it never got to, whatever the reason: a resume
     * only restarts stopped or failed batches, so in the batch nothing would ever validate them.
     */
    suspend fun modifyBuildState(buildId: String, state: BuildState, message: String?, scope: OwnerScope): BuildTransition {
        val transition = buildRepo.transitionStatus(buildId, state, message, scope)
        if (transition is BuildTransition.Applied) {
            logger.info("[build=$buildId] ${transition.previous} -> $state${message?.let { " ($it)" } ?: ""}")
        }
        val ended = when (transition) {
            is BuildTransition.Applied -> state.isTerminal
            is BuildTransition.Unchanged -> transition.current.isTerminal
            BuildTransition.NotFound -> false
        }
        if (ended) {
            val reset = taskRepo.resetRunningTasksOfBuild(buildId, scope)
            if (reset > 0) logger.info("[build=$buildId] Returned $reset RUNNING tasks to PENDING")
            if (buildRepo.findById(buildId, scope)?.succeeded == true) releaseLeftoverTasks(buildId, scope)
        }
        return transition
    }

    private suspend fun releaseLeftoverTasks(buildId: String, scope: OwnerScope) {
        val released = taskRepo.releasePendingTasksOfBuild(buildId, scope)
        if (released > 0) logger.info("[build=$buildId] Succeeded with $released tasks left PENDING; released them from its batch")
    }
}
