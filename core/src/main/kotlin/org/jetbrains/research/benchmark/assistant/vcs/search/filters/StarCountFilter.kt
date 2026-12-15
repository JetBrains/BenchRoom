package org.jetbrains.research.benchmark.assistant.vcs.search.repository

import org.jetbrains.research.benchmark.assistant.vcs.exceptions.GraphQLNotSupportedException
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository

/**
 * Renders a GitHub `stars:` search qualifier from optional (inclusive) bounds:
 * `min..max` when both are set, `>=min` or `<=max` when only one is, and `null` when neither is.
 */
private fun starsQualifier(minStars: Int?, maxStars: Int?): Pair<String, String>? {
    val value = when {
        minStars != null && maxStars != null -> "$minStars..$maxStars"
        minStars != null -> ">=$minStars"
        maxStars != null -> "<=$maxStars"
        else -> return null
    }
    return "stars" to value
}

class StarCountFilter(
    val minStars: Int,
    val maxStars: Int? = null,
    val repoService: RepoService,
) : RepositoryFilter() {

    override fun getGraphQLFilter(): Pair<String, String>? = starsQualifier(minStars, maxStars)

    override suspend fun validate(item: Repository): Boolean {
        if (!repoService.supportsGraphQL) throw GraphQLNotSupportedException("Star count filtering via GraphQL is not supported by this VCS provider")
        return true
    }
}

internal fun StarCountFilter?.starsQualifierCappedAt(windowMaxStars: Int?): Pair<String, String>? {
    val strictestMaxStars = listOfNotNull(this?.maxStars, windowMaxStars).minOrNull()
    return starsQualifier(this?.minStars, strictestMaxStars)
}