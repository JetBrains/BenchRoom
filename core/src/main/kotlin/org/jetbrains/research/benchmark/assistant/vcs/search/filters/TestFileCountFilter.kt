package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.isTestHeuristic
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter

class TestFileCountFilter(
    val minTestFiles : Int,
    val repoService: RepoService,
) : RepositoryFilter() {
    override val isExpensive: Boolean = true

    override suspend fun validate(repo: Repository): Boolean {
        val projectPaths = repoService.getPathsRecursively(
            repoOwner = repo.owner,
            repoName = repo.name,
            sha = repo.defaultBranchRef.head,
        )

        return projectPaths.count { isTestHeuristic(it) }.let { testFileCount ->
            if (testFileCount < minTestFiles) {
                logger.debug { "Repository ${repo.owner}/${repo.name} has $testFileCount test files which is less than $minTestFiles" }
                false
            } else true
        }
    }

}