package org.jetbrains.research.benchmark.assistant.util

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FileChangeMode
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.common.util.isDiffHeader
import org.jetbrains.research.benchmark.assistant.common.util.parseDiffHeaderPaths

/**
 * Utility class for parsing Git diff strings into FilePatch objects.
 */
internal object PatchParser {
    /**
     * Parses a unified Git diff string into a list of file patches, each represented as a FilePatch.
     * Each FilePatch contains the file path, old path, new path, and diff content.
     *
     * The method processes the Git diff line by line, identifying file change blocks
     * that start with a "diff --git" line. It groups all subsequent lines until the next
     * "diff --git" line as the diff content for the corresponding file path.
     *
     * @param diff The unified Git diff string to parse.
     * It should contain one or more "diff --git" headers,
     * followed by related diff content for each file.
     * @return A list of FilePatch objects with all fields properly set.
     */
    fun parseFilePatches(diff: String): List<FilePatch> {
        val result = mutableListOf<FilePatch>()
        val lines = diff.lines()

        var currentHeader: String? = null
        val currentBody = mutableListOf<String>()

        for (line in lines) {
            if (isDiffHeader(line)) {
                // Save previous file's patch
                if (currentHeader != null) {
                    addFilePatchToResult(result, currentHeader, currentBody)
                }
                currentBody.clear()
                currentHeader = line
            }
            currentBody.add(line)
        }

        // Save last file's patch
        if (currentHeader != null) {
            addFilePatchToResult(result, currentHeader, currentBody)
        }

        return result
    }

    /**
     * Helper method to create a FilePatch from the current header and body and add it to the result list.
     *
     * @param result The list to add the created FilePatch to.
     * @param currentHeader The current diff header.
     * @param currentBody The current diff body.
     */
    private fun addFilePatchToResult(
        result: MutableList<FilePatch>,
        currentHeader: String,
        currentBody: List<String>
    ) {
        val (oldPath, newPath) = parseDiffHeaderPaths(currentHeader)
        val diffContent = currentBody.joinToString("\n")
        val mode = when {
            currentBody.any { it.startsWith("new file mode") } -> FileChangeMode.ADDED
            currentBody.any { it.startsWith("deleted file mode") } -> FileChangeMode.DELETED
            oldPath != newPath -> FileChangeMode.RENAMED
            else -> FileChangeMode.MODIFIED
        }
        result.add(FilePatch(
            newPath = newPath,
            diff = diffContent,
            oldPath = oldPath,
            mode = mode
        ))
    }
}
