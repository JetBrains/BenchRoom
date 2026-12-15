package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService
import org.jetbrains.research.benchmark.assistant.vcs.common.filters.FileClassifier

class HasTestFileCommitFilter(
    val commitService: CommitService,
    val fileExtensions: List<String>
): CommitFilter() {

    override suspend fun validate(commit: Commit): Boolean {
        val filePatches = commitService.getFilePatches(commit)
        val hasTestFile = with (FileClassifier(fileExtensions)) {
            filePatches.hasTestFile()
        }
        if (!hasTestFile) commit.logger.debug { "Commit ${commit.sha} does not change any test files" }
        return hasTestFile
    }

}
