package org.jetbrains.research.benchmark.assistant.common.util

private val DIFF_HEADER = Regex("""diff --git a/(.+?) b/(.+)""")

fun isDiffHeader(line: String): Boolean = line.startsWith("diff --git")

/** The old and the new path of a `diff --git a/<old> b/<new>` line. */
fun parseDiffHeaderPaths(header: String): Pair<String, String> {
    val match = DIFF_HEADER.find(header) ?: error("Malformed diff header: $header")
    val (oldPath, newPath) = match.destructured
    return oldPath to newPath
}
