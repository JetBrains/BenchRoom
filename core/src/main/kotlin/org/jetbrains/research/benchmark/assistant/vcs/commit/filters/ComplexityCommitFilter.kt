package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService

class ComplexityCommitFilter(
    val commitService: CommitService,
    val maxFiles: Int
) : CommitFilter() {

    override suspend fun validate(commit: Commit): Boolean {
        val changedFiles = commitService.getFilePatches(commit).size
        if (changedFiles > maxFiles) {
            commit.logger.debug { "Commit ${commit.sha} failed validation due to complexity: changedFiles=$changedFiles" }
            return false
        }
        return true
    }
}
