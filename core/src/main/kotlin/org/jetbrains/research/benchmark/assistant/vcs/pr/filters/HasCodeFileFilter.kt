package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.isTestHeuristic
import org.jetbrains.research.benchmark.assistant.vcs.common.filters.FileClassifier
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest

/**
 * A filter for pull requests to ensure they include modifications to code files.
 *
 * This filter evaluates the file paths in a pull request to determine if any of the modified
 * files represent actual code changes. It specifically excludes files that are heuristically determined to be tests.
 */
class HasCodeFileFilter(
    val fileExtensions: List<String>,
    val prService: PRService,
) : PullRequestFilter() {
    override suspend fun validate(pr: PullRequest): Boolean {
        val filePatches = prService.getFilePatches(pr.identifier)
        val hasCodeFile = with (FileClassifier(fileExtensions)) {
            filePatches.hasCodeFile()
        }
        if (!hasCodeFile) pr.logger.debug { "PR ${pr.number} does not change any code files" }
        return hasCodeFile
    }
}
