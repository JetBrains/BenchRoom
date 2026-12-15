package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService
import org.jetbrains.research.benchmark.assistant.vcs.common.filters.ExcludedDirectories

/** Rejects a commit that only changes files in [directories]; a commit that also changes files elsewhere passes. */
class ExcludedDirectoriesCommitFilter(
    val commitService: CommitService,
    val directories: List<String>,
) : CommitFilter() {
    private val excluded = ExcludedDirectories(directories)

    override suspend fun validate(item: Commit): Boolean {
        val onlyExcluded = excluded.containsAll(commitService.getFilePatches(item))
        if (onlyExcluded) item.logger.debug { "Commit ${item.sha} only changes files in ${directories.joinToString()}" }
        return !onlyExcluded
    }
}
