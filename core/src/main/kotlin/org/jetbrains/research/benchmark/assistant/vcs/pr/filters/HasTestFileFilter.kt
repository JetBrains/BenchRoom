package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.isTestHeuristic
import org.jetbrains.research.benchmark.assistant.vcs.common.filters.FileClassifier
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest

/**
 * A filter for pull requests to ensure they include modifications to test-related files.
 *
 * This filter evaluates the file paths in a pull request to determine if any of the modified
 * files are test-related. Files are heuristically determined to be tests/code.
 */
class HasTestFileFilter(
    val fileExtensions: List<String>,
    val prService: PRService,
) : PullRequestFilter() {
    override suspend fun validate(pr: PullRequest): Boolean {
        val filePatches = prService.getFilePatches(pr.identifier)
        val hasTestFile = with (FileClassifier(fileExtensions)) {
            filePatches.hasTestFile()
        }
        if (!hasTestFile) pr.logger.debug { "PR ${pr.number} does not change any test files" }
        return hasTestFile
    }
}
