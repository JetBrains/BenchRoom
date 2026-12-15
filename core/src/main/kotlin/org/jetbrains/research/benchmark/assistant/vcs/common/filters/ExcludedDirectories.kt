package org.jetbrains.research.benchmark.assistant.vcs.common.filters

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch

/**
 * Directories of a repository whose changes make no task, e.g. an open-source `community/` subtree: a task that only
 * changes files there has its solution in public history.
 */
internal class ExcludedDirectories(directories: List<String>) {
    // `community`, `./community/` and `/community` all mean the top-level directory `community/`
    private val prefixes = directories
        .map { it.trim().removePrefix("./").trim('/') }
        .filter { it.isNotEmpty() }
        .map { "$it/" }

    /** True if every file [patches] change lies in an excluded directory; a rename counts by both of its paths. */
    fun containsAll(patches: List<FilePatch>): Boolean =
        prefixes.isNotEmpty() && patches.isNotEmpty() && patches.all { patch ->
            listOf(patch.oldPath, patch.newPath).filter { it != DEV_NULL }.all { path -> prefixes.any { path.startsWith(it) } }
        }

    private companion object {
        const val DEV_NULL = "/dev/null"
    }
}
