package org.jetbrains.research.benchmark.assistant.search.stage

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.statistics.SearchStatsCollector
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.vcs.exceptions.RateLimitExceededException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Represents an abstract processing stage in a search pipeline, handling input and output items
 * with specified formats and serialization strategies.
 * In this search pipeline, the first stage starts the search and writes to an output.
 * The following stages read from the output of the previous stage and write it to the given output.
 * This architecture ensures the maximum capability when we search in repositories when collecting benchmark.
 *
 * The `SearchStage` class provides the necessary functionality to process a single input item or
 * a standalone process with no input, handle exceptions during processing, and manage the input
 * and output file lifecycle. It supports retry mechanisms for failed processing attempts up to a
 * defined maximum threshold.
 *
 * This class is abstract and requires specific implementations for the processing logic
 * via the `process` method.
 *
 * @param Input The type of the input item, which should be serializable.
 * @param Output The type of the output item, which should be serializable.
 */
abstract class SearchStage<Input, Output>(
    protected val storage: SearchStorage,
    protected val statsCollector: SearchStatsCollector,
) {
    abstract val inputSlot: StageDataSlot?
    abstract val inputItemSerializer: KSerializer<Input>
    abstract val output: StageOutput<Output>

    open val stageId: String
        get() = this::class.simpleName ?: "UnknownStage"


    val logger = LoggerFactory.create(requireNotNull(this::class))

    abstract suspend fun process(item: Input? = null): ProcessResult<Output>

    /**
     * Safely processes the given input item and returns the result. If an exception occurs during
     * processing, the method will handle it and return null.
     *
     * @param item The input item to be processed. This is an optional parameter and can be null.
     * @return The processed output if successful, or null if an exception occurs or if processing fails.
     */
    suspend fun safeProcess(item: Input? = null): List<Output>? = safeProcessInternal(item).items

    private suspend fun safeProcessInternal(item: Input? = null): SafeProcessOutcome<Output> {
        return try {
            val processResult = process(item)
            waitForRateLimitReset(processResult.exception)
            SafeProcessOutcome(processResult.items, failure = null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: CredentialRejectedException) {
            throw e
        } catch (e: Exception) {
            logger.error(e) { "Error during processing: ${e.message}" }
            // This means that we will not save anything in the files and will retry the same step
            // (after increasing the attempt number in the input file)
            SafeProcessOutcome(items = null, failure = e)
        }
    }

    /**
     * Counts the **output** items that are already available in cache but haven't been processed yet.
     * This info can be used for stopping the search.
     * For example, if [RepoSearchStage.countPendingOutputs] returns 10,
     * it means that 10 repos have already been found, but we haven't searched for PRs in those repos.
     */
    suspend fun countPendingOutputs(): Int = output.countPending()

    /**
     * Executes the processing logic for the given stage.
     *
     * This method performs the following actions:
     * - Prepares the input for processing by ensuring it exists and is initialized.
     * - Reads and processes the first item from the input, if available.
     *   - On successful processing, the item is removed from the input and the outputs are saved.
     *   - On failure, the input item is updated to reflect the failed attempt.
     * - If no input is available, performs independent processing without an input item.
     *   - Saves the outputs generated during this process if successful.
     *
     * @return The total number of outputs produced by the processing. Returns `0` if no processing
     *         action occurs or if processing fails for all attempts.
     */
    suspend fun run(): Int {
        val timeMark = TimeSource.Monotonic.markNow()
        var succeeded = false
        var itemsProduced = 0
        var failure: Throwable? = null
        try {
            if (inputSlot != null) {

                // If an item exists, we process it. Otherwise, we just finish the run
                val currentInput = storage.readNewItemToProcess(inputSlot!!, inputItemSerializer) ?: run {
                    succeeded = true
                    return 0 // No items to process
                }

                val processOutcome = safeProcessInternal(currentInput.value)
                val collectedOutputs = processOutcome.items

                // Outputs are saved before the input is marked SUCCESS: otherwise a failed save
                // (e.g. an orchestrator upload error) would lose them with no retry.
                val saveFailure = collectedOutputs?.let { safeSaveInOutput(it) }
                if (collectedOutputs != null && saveFailure == null) {
                    storage.updateItemStatus(inputSlot!!, currentInput, TaskStatus.SUCCESS, inputItemSerializer)
                    succeeded = true
                    itemsProduced = collectedOutputs.size
                    return collectedOutputs.size
                } else {
                    storage.recordFailedAttempt(inputSlot!!, currentInput, inputItemSerializer)
                    failure = saveFailure ?: processOutcome.failure
                    return 0
                }
            }

            // Input is null. So, the process initiation is independent of any other input
            val outcome = safeProcessInternal()
            val collectedOutputs = outcome.items
            val saveFailure = collectedOutputs?.let { safeSaveInOutput(it) }
            return if (collectedOutputs != null && saveFailure == null) {
                succeeded = true
                itemsProduced = collectedOutputs.size
                collectedOutputs.size
            } else {
                if (collectedOutputs == null) println("No output found")
                failure = saveFailure ?: outcome.failure
                0
            }
        } finally {
            statsCollector.recordStageRun(
                stageId = stageId,
                succeeded = succeeded,
                itemsProduced = itemsProduced,
                elapsedMs = timeMark.elapsedNow().inWholeMilliseconds,
                failure = failure,
            )
        }
    }

    suspend fun saveInOutput(items: List<Output>) = output.save(items)

    private suspend fun safeSaveInOutput(items: List<Output>): Exception? =
        try {
            saveInOutput(items)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error(e) { "Error saving ${items.size} output item(s): ${e.message}" }
            e
        }

    suspend fun waitForRateLimitReset(exception: Exception?) {
        if (exception == null) return
        if (exception !is RateLimitExceededException) return

        val retryAt = exception.retryAt
        val timeToWait = retryAt.minus(Clock.System.now()) + 5.seconds // Add a small margin

        logger.info { "Rate limit was exceeded. Waiting for rate limit reset: ${timeToWait.inWholeMinutes} minutes" }

        delay(timeToWait)
    }
}

@Serializable
data class SearchItem<T>(
    val value: T,
    val attempt: Int = 0,
    val status: TaskStatus = TaskStatus.PENDING,
)

@Serializable
data class SearchItemSet<T>(
    val items: List<SearchItem<T>>
)


data class ProcessResult<T>(
    val items: List<T>?,
    val exception: Exception?
)

private data class SafeProcessOutcome<T>(
    val items: List<T>?,
    val failure: Throwable?,
)
