package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.repository.matchesAllGroups
import org.jetbrains.research.benchmark.assistant.vcs.repository.pathDepth
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter

class FileContentMatchesFilter(
    val filePathSuffixes: List<String>,
    val requiredGroups: List<Group>,
    val repoService: RepoService,
    val maxFilesToRead: Int = 20,
    val maxDepth: Int = 2,
) : RepositoryFilter() {

    override val isExpensive: Boolean = true

    override suspend fun validate(repo: Repository): Boolean {
        if (requiredGroups.isEmpty()) return true

        val matchingPaths = repoService.getPathsRecursively(
            repoOwner = repo.owner,
            repoName = repo.name,
            sha = repo.defaultBranchRef.head
        ).filter { path -> pathMatchesOtherPath(path) }.take(maxFilesToRead)

        val contentsByPath = repoService.readFiles(
            repo.owner, repo.name, repo.defaultBranchRef.head, matchingPaths
        )

        if (contentsByPath.isEmpty()) {
            logger.debug { "Repository ${repo.owner}/${repo.name} has no readable files matching $filePathSuffixes" }
            return false
        }

        val content = contentsByPath.values.joinToString("\n")
        val allGroupsMatch = content.matchesAllGroups(requiredGroups)
        if (!allGroupsMatch) {
            logger.debug { "Repository ${repo.owner}/${repo.name} content does not satisfy all required pattern groups" }
        }

        return allGroupsMatch
    }

    /**
     * Decides whether [path] should be read for content matching.
     *
     * An explicitly-provided full path (a suffix that equals the path exactly) is always considered,
     * regardless of depth — the user asked for that specific file. Otherwise the path must be within
     * [maxDepth] and end with one of the configured suffixes.
     */
    private fun pathMatchesOtherPath(path: String): Boolean {
        if (filePathSuffixes.contains(path)) return true

        val isWithinDepthLimit = path.pathDepth() <= maxDepth
        val hasMatchingSuffix = filePathSuffixes.any { suffix -> path.endsWith(suffix) }
        return isWithinDepthLimit && hasMatchingSuffix
    }

    data class Group(val patterns: List<Regex>) {
        constructor(vararg patterns: Regex) : this(patterns.toList())

        fun matches(content: String): Boolean = patterns.any { it.containsMatchIn(content) }
    }
}
