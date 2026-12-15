package org.jetbrains.research.benchmark.assistant.vcs.repository

import org.jetbrains.research.benchmark.assistant.vcs.search.filters.FileContentMatchesFilter
import java.nio.file.Paths

/** Number of path segments including the file name (e.g. `a/b/pom.xml` == 3). */
internal fun String.pathDepth(): Int = Paths.get(this).normalize().nameCount

/**
 * Returns true if the string satisfies every group in [requiredGroups] (all groups must match). An
 * empty [requiredGroups] matches everything.
 *
 * This is the content-matching core shared by the file-content repository filter and the default
 * (regex-based) dependency lookup on a project metadata provider.
 */
internal fun String.matchesAllGroups(requiredGroups: List<FileContentMatchesFilter.Group>): Boolean =
    requiredGroups.all { it.matches(this) }