package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService
import org.jetbrains.research.benchmark.assistant.vcs.common.filters.FileClassifier

class HasCodeFileCommitFilter(
    val commitService: CommitService,
    val fileExtensions: List<String>,
): CommitFilter() {

    override suspend fun validate(commit: Commit): Boolean {
        val filePatches = commitService.getFilePatches(commit)
        val hasCodeFile = with (FileClassifier(fileExtensions)) {
            filePatches.hasCodeFile()
        }
        if(!hasCodeFile) commit.logger.debug { "Commit ${commit.sha} does not change any code files" }
        return hasCodeFile
    }

}