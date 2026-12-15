package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter

class ContainsFileFilter(
    val containsAllFiles: List<String>,
    val containsAtLeastOneFiles: List<String>,
    val repoService: RepoService,
    ) : RepositoryFilter() {

    override val isExpensive: Boolean = true

    override suspend fun validate(repo: Repository): Boolean {
        val allFiles = (containsAllFiles + containsAtLeastOneFiles).toSet()
        if (allFiles.isEmpty()) return true
        // check if requested files exists
        val searchResult = findPaths(
            filesToSearch = allFiles,
            existingPaths = repoService.getPathsRecursively(
                repoOwner = repo.owner,
                repoName = repo.name,
                sha = repo.defaultBranchRef.head,
            )
        )

        val allFilesPresent = containsAllFiles.isEmpty() ||
                containsAllFiles.all { searchResult[it] != null }

        val anyFilePresent = containsAtLeastOneFiles.isEmpty() ||
                containsAtLeastOneFiles.any { searchResult[it] != null }

        if (!allFilesPresent) {
            logger.debug { "Repository ${repo.owner}/${repo.name} does not contain all of: $containsAllFiles" }
        }
        if (!anyFilePresent) {
            logger.debug { "Repository ${repo.owner}/${repo.name} does not contain any of: $containsAtLeastOneFiles" }
        }

        return allFilesPresent && anyFilePresent
    }

    /**
     * Maps a set of file names to paths where the files are located, if found in the given existing paths.
     *
     * @param filesToSearch A set of file names to search for.
     * @param existingPaths An optional set of paths to search within.
     * @return A map where the keys are the file names from the `filesToSearch` set, and the values are the
     * corresponding paths from `existingPaths` where the files were found, or `null` if a file was not found.
     */
    private fun findPaths(
        filesToSearch: Set<String>,
        existingPaths: Set<String>
    ): Map<String, String?> =
        // For each search file, return the detected path if found
        filesToSearch.associateWith { file ->
            existingPaths.firstOrNull { path -> path.endsWith(file) }
        }

}