package org.jetbrains.research.benchmark.assistant.vcs.common.filters

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.isTestHeuristic

internal class FileClassifier(val fileExtensions: List<String>) {
    fun List<FilePatch>.hasCodeFile(): Boolean {
        // Check if any file changed from test to non-test or vice versa
        val hasTypeChangeFile = this.any {
            isTestHeuristic(it.newPath) != isTestHeuristic(it.oldPath)
        }
        if (hasTypeChangeFile) return false

        return this.any {
            !isTestHeuristic(it.newPath) && fileExtensions.any { ext -> it.newPath.endsWith(ext) }
        }
    }

    fun List<FilePatch>.hasTestFile(): Boolean {
        // Check if any file changed from test to non-test or vice versa
        val hasTypeChangeFile = this.any {
            isTestHeuristic(it.newPath) != isTestHeuristic(it.oldPath)
        }
        if (hasTypeChangeFile) return false

        return this.any {
            isTestHeuristic(it.newPath) && fileExtensions.any { ext -> it.newPath.endsWith(ext) }
        }
    }
}

