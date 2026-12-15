package org.jetbrains.research.benchmark.assistant.tools.search.common

import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import org.jetbrains.research.benchmark.assistant.util.ProgressUtils
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.cancelAndJoin
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.minutes


/**
 * Concurrently scans items from a Flow provided by [itemFlowProvider], evaluates them against [filters],
 * and collects accepted items until [stopWhenAcceptedCountReaches] is met or the source flow completes.
 *
 * Type parameters:
 * - T: item type produced by the flow.
 * - F: filter type used by [itemPassesFilters].
 *
 * Concurrency:
 * Items are processed with at most [concurrency] coroutines guarded by a [kotlinx.coroutines.sync.Semaphore].
 * Each item is checked once; pagination cursors reported by [extractSearchCursor] are tracked.
 *
 * Progress:
 * Uses [ProgressUtils] to report overall progress and the number
 * of accepted items. For each accepted item, [onItemAccepted] is invoked.
 *
 * Bonus search:
 * When the upstream flow completes and the threshold [stopWhenAcceptedCountReaches] was reached, the jobs that are
 * still running get up to [BONUS_MODE_TIMEOUT] to finish, and whatever they accept is kept as bonus items; the
 * ones still running after that are cancelled. When the flow ran out before the threshold, waits for all jobs.
 *
 * @param itemFlowProvider Supplier of a Flow of items, accepting a [SearchCursor] for pagination.
 * @param itemPassesFilters Suspended predicate that returns true if an item matches provided [filters].
 * @param onItemAccepted Callback invoked for every accepted item (can be called from multiple coroutines).
 * @param progressLabel Label shown by ProgressUtils during the search.
 * @param extractSearchCursor Extracts pagination info from an item for cursor tracking.
 * @param stopWhenAcceptedCountReaches Stop condition: stop after at least this many items are accepted.
 * @param startingCursor The cursor the search resumed from, used to compute the resume cursor.
 * @param filters Filters to apply to each item.
 * @param concurrency Maximum number of items processed concurrently.
 */
internal class ConcurrentSearch<T, F>(
    private val itemFlowProvider: (SearchCursor) -> Flow<T>,
    private val itemPassesFilters: suspend (T, List<F>) -> Boolean,
    private val onItemAccepted: (T) -> Unit = {},
    private val progressLabel: String,
    private val extractSearchCursor: (T) -> SearchCursor,
    private val stopWhenAcceptedCountReaches: Int,
    private val startingCursor: SearchCursor,
    private val filters: List<F>,
    private val concurrency: Int = 30,
) {
    private val logger = LoggerFactory.create(ConcurrentSearch::class)
    private val processedCursors = Collections.synchronizedList(mutableListOf<SearchCursor>())

    suspend fun execute(): SearchResult<T> {
        val result = tryExecute(startingCursor)
        if (result.exception is InvalidCursorException) {
            logger.warning { "Invalid cursor detected, retrying from initial cursor. Message: ${result.exception.message}" }
            return retryFromInitialCursor()
        }
        return result
    }

    private suspend fun retryFromInitialCursor(): SearchResult<T> {
        processedCursors.clear()
        val accepted = Collections.synchronizedList(mutableListOf<T>())
        val lastPage = LastPage(SearchCursor.INITIAL.page)
        return collectItems(accepted, lastPage, SearchCursor.INITIAL)
    }

    private suspend fun tryExecute(cursor: SearchCursor): SearchResult<T> {
        val accepted = Collections.synchronizedList(mutableListOf<T>())
        val lastPage = LastPage(cursor.page)
        try {
            return collectItems(accepted, lastPage, cursor)
        } catch (e: CancellationException) {
            throw e
        } catch (e: InvalidCursorException) {
            return SearchResult(accepted, cursor, e)
        } catch (e: CredentialRejectedException) {
            throw e
        } catch (e: Exception) {
            logger.error { "${e.message}. Returning ${accepted.size} detected $progressLabel." }
            val resumeCursor = processedCursors.toResumeCursor(cursor, lastPage.value)
            return SearchResult(accepted, resumeCursor, e)
        }
    }

    private suspend fun collectItems(
        accepted: MutableList<T>,
        lastPage: LastPage,
        cursor: SearchCursor
    ): SearchResult<T> = coroutineScope {
        val searchShouldStop = AtomicBoolean(false)
        val semaphore = Semaphore(concurrency)
        val progress = ProgressUtils<T>(progressLabel)
        val jobs: MutableList<ItemJob<T>> = Collections.synchronizedList(mutableListOf())
        logger.debug { "Starting concurrent search: label=$progressLabel, concurrency=$concurrency, stopAt=$stopWhenAcceptedCountReaches" }
        itemFlowProvider(cursor)
            .takeWhile { !searchShouldStop.get() }
            .collect { item ->
                semaphore.acquire()

                val job = launch {
                    try {
                        handleItem(
                            item = item,
                            accepted = accepted,
                            searchShouldStop = searchShouldStop,
                            progress = progress,
                            lastPage = lastPage,
                            jobs = jobs
                        )
                    } finally {
                        semaphore.release()
                    }
                }

                jobs.add(ItemJob(item, job))
            }
        // Found enough items, probably some more jobs running
        val unfinished = if (searchShouldStop.get()) { // Waiting for bonus jobs
            searchBonusItems(jobs, progress, accepted)
        } else { // Flow is empty, but not enough items found, waiting for all of them to finish
            jobs.map { it.job }.joinAll()
            emptyList()
        }
        progress.finished(accepted)
        val resumeCursor = processedCursors.toResumeCursor(cursor, lastPage.value)
        logger.debug { "Concurrent search finished: accepted=${accepted.size}, resumeCursor=$resumeCursor" }
        return@coroutineScope SearchResult(accepted, resumeCursor, null, unfinished)
    }

    /*
    * Checks if an item passes filters, if yes, add it to the accepted list.
    * As soon as the stop limit is reached, stops the search (producing of new jobs by the flow)
    * Even if the search should stop, can accept items (used in bonus mode)
    */
    private suspend fun handleItem(
        item: T,
        accepted: MutableList<T>,
        searchShouldStop: AtomicBoolean,
        progress: ProgressUtils<T>,
        lastPage: LastPage,
        jobs: List<ItemJob<T>>,
    ) {
        val itemCursor = extractSearchCursor(item)
        processedCursors.add(itemCursor)
        // Advance the last page we've reached. Skip first-page items (null cursor): their page identity
        // can't distinguish windows, so we'd rather keep the previous concrete page as the resume point.
        if (itemCursor.pageCursor != null) lastPage.value = itemCursor.page

        val passes = itemPassesFilters(item, filters)
        if (passes) {
            progress.incrementDetected()
            onItemAccepted(item)
            accepted.add(item)
            logger.debug { "Item accepted (accepted=${accepted.size})" }
        } else {
            logger.debug { "Item skipped by filters" }
        }

        if (accepted.size >= stopWhenAcceptedCountReaches) {
            searchShouldStop.set(true)
            logger.debug { "Stop condition reached: accepted=${accepted.size}, threshold=$stopWhenAcceptedCountReaches" }
        }

        progress.incrementCounter()
        if (searchShouldStop.get()) {
            progress.printProgress(jobs.size)
        } else {
            progress.printProgress()
        }
    }

    /**
     * Lets the bonus jobs — the ones still running when the stop condition was reached — finish, and keeps
     * whatever they accept. Their work is already paid for in API calls, so cancelling it wastes the calls,
     * but the real reason to wait is the resume cursor: [handleItem] records an item's cursor *before*
     * filtering it, so a cancelled job still counts as processed and its item is skipped for good on the
     * next run. Slow items are by definition over-represented among the ones still running, so cancelling
     * eagerly drops exactly the heaviest candidates.
     *
     * Jobs that outlive [BONUS_MODE_TIMEOUT] are cancelled and lost that way — the timeout only exists to
     * keep one pathological item from stalling the search. Their items are returned so the caller can
     * report what the run never got to look at.
     */
    private suspend fun searchBonusItems(
        jobs: List<ItemJob<T>>,
        progress: ProgressUtils<T>,
        accepted: List<T>,
    ): List<T> {
        val running = jobs.count { it.job.isActive }
        if (running == 0) return emptyList()
        // Those jobs keep appending to `accepted`; a synchronized list still needs its monitor held to
        // be iterated safely.
        progress.earlyFinished(synchronized(accepted) { accepted.toList() }, running)
        logger.info {
            "Stop condition reached, waiting up to ${BONUS_MODE_TIMEOUT.inWholeMinutes} min " +
                "for $running bonus job(s) to finish."
        }
        try {
            withTimeout(BONUS_MODE_TIMEOUT) { jobs.map { it.job }.joinAll() }
        } catch (_: TimeoutCancellationException) {
            val unfinished = jobs.filter { it.job.isActive }
            logger.warning {
                "Timeout of ${BONUS_MODE_TIMEOUT.inWholeMinutes} min reached, cancelling " +
                    "${unfinished.size} remaining bonus job(s). Their items count as processed, so the " +
                    "resume cursor skips them."
            }
            unfinished.forEach { it.job.cancelAndJoin() }
            return unfinished.map { it.item }
        }
        return emptyList()
    }

    /** A job kept next to the item it is checking, so the ones cancelled on timeout can be named. */
    private data class ItemJob<T>(val item: T, val job: Job)

    /** Mutable holder for the last [Page] reached, shared across the item-processing coroutines. */
    private class LastPage(var value: Page)

    companion object {
        /**
         * How long bonus mode waits for the jobs still running once the search has hit its threshold. This
         * used to be `bonus_mode_timeout_seconds` on the main config; it is fixed now because it is a safety
         * valve for a stuck item, not a tuning knob — see [searchBonusItems] for what expiring it costs.
         */
        private val BONUS_MODE_TIMEOUT = 10.minutes
    }
}
