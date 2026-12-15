package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import org.jetbrains.research.benchmark.assistant.vcs.common.filters.ExcludedDirectories
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest

/** Rejects a pull request that only changes files in [directories]; one that also changes files elsewhere passes. */
class ExcludedDirectoriesFilter(
    val directories: List<String>,
    val prService: PRService,
) : PullRequestFilter() {
    private val excluded = ExcludedDirectories(directories)

    override suspend fun validate(pr: PullRequest): Boolean {
        val onlyExcluded = excluded.containsAll(prService.getFilePatches(pr.identifier))
        if (onlyExcluded) pr.logger.debug { "PR ${pr.number} only changes files in ${directories.joinToString()}" }
        return !onlyExcluded
    }
}
