package org.jetbrains.research.benchmark.assistant.vcs

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import io.ktor.utils.io.CancellationException
import org.jetbrains.research.benchmark.assistant.util.createFileLogger
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.vcs.exceptions.GraphQLNotSupportedException
import org.jetbrains.research.benchmark.assistant.vcs.exceptions.RateLimitExceededException

private val logger = LoggerFactory.createFileLogger()

/**
 * Common interface for all types of search filters.
 * This interface is implemented by both PullRequestFilter and RepositoryFilter.
 */
abstract class SearchFilter<T> {
    abstract suspend fun validate(item: T): Boolean

    /** An item the filter could not check is rejected: letting it through would accept it unchecked. */
    suspend fun safeValidate(item: T): Boolean{
        return try {
            validate(item)
        } catch(e: GraphQLNotSupportedException) {
            throw e
        } catch(e: CancellationException) {
            throw e
        } catch(e: RateLimitExceededException) {
            throw e
        } catch(e: CredentialRejectedException) {
            throw e
        } catch(e: Exception) {
            logger.error(e) { "$filterId failed, rejecting the item: ${e.message}" }
            false
        }
    }

    /**
     * Indicates whether applying this filter is expensive. Marking it as expensive will make sure it is executed after
     * the filters that are marked non-expensive.
     *
     * @return `true` if the filter is expensive to compute or validate, `false` otherwise.
     */
    open val isExpensive: Boolean
        get() = false

    open val filterId: String
        get() = this::class.simpleName ?: "UnknownFilter"
}



/**
 * Checks if the provided item passes all the given filters.
 *
 * The method first separates the filters into two categories: non-expensive and expensive filters,
 * based on the `isExpensive` property of each filter. Non-expensive filters are validated first,
 * followed by expensive filters. If the item fails any filter's validation, the method returns `false`.
 *
 * @param T The type of the item to be validated.
 * @param R A type of filters that extends the `SearchFilter` interface, used to validate the item.
 * @param item The item to be tested against the given list of filters.
 * @param filters A list of filters used to validate the item. Each filter defines criteria that the item must satisfy.
 * @param onDecision Optional callback invoked once per filter that is actually evaluated, with the filter id and whether
 * the item passed. Filters that are short-circuited after an earlier rejection are not reported.
 * @return `true` if the item passes all the filters, `false` otherwise.
 */
suspend fun <T, R: SearchFilter<T>> passesFilters(
    item: T,
    filters: List<R>,
    onDecision: ((filterId: String, accepted: Boolean) -> Unit)? = null,
): Boolean{
    val (nonExpensive, expensive) = filters.partition { !it.isExpensive }
    nonExpensive.forEach { filter ->
        val passed = filter.safeValidate(item)
        onDecision?.invoke(filter.filterId, passed)
        if (!passed) return false
    }

    expensive.forEach { filter ->
        val passed = filter.safeValidate(item)
        onDecision?.invoke(filter.filterId, passed)
        if (!passed) return false
    }

    return true
}
