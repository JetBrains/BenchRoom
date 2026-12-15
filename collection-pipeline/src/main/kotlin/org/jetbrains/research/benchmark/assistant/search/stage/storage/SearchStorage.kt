package org.jetbrains.research.benchmark.assistant.search.stage.storage

import java.io.IOException
import kotlinx.serialization.KSerializer
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot

/**
 * A local dataset write that failed. The local writers write the whole task before they replace what the dataset holds
 * for it, so the write can be retried. An orchestrator write that fails throws a plain [IOException] instead.
 */
class DatasetWriteException(instanceId: String, cause: Throwable) :
    IOException("Writing $instanceId to the dataset failed: ${cause.message}", cause)

/**
 * The files of a local run: the slots between the search stages, where each stage takes its input from one slot and
 * puts its output in the next, and the run's dataset. The local validation storage keeps its tasks in slots too.
 */
interface SearchStorage {
    suspend fun <T> readNewItemToProcess(slot: StageDataSlot, serializer: KSerializer<T>): SearchItem<T>?
    suspend fun <T> countPendingItems(slot: StageDataSlot, serializer: KSerializer<T>): Int
    suspend fun <T> saveNewItems(slot: StageDataSlot, newItems: List<SearchItem<T>>, serializer: KSerializer<T>)

    suspend fun <T> updateItemStatus(slot: StageDataSlot, item: SearchItem<T>, newStatus: TaskStatus, serializer: KSerializer<T>)

    /**
     * Counts a failed try at [item]. It goes back to PENDING for another try, or becomes FAILED once it has had
     * [MAX_ATTEMPTS] tries. Returns true when that was its last try.
     */
    suspend fun <T> recordFailedAttempt(slot: StageDataSlot, item: SearchItem<T>, serializer: KSerializer<T>): Boolean

    /** Writes a finished task to the run's dataset, in place of an earlier version of it. */
    suspend fun saveFullTask(task: SWETask)

    /**
     * Saves [newItems] in place of the items in [slot] equal to them. The slot keeps an earlier run's finished items,
     * and items are found again by equality, so an equal item left beside a new one would take its status changes.
     */
    suspend fun <T> replaceItems(slot: StageDataSlot, newItems: List<SearchItem<T>>, serializer: KSerializer<T>)

    /** Every item in [slot], whatever its status. */
    suspend fun <T> readAllItemsInSlot(slot: StageDataSlot, serializer: KSerializer<T>): List<SearchItem<T>>

    /** Whether [StageDataSlot.TASK_INSTANCES], the tasks the search found, holds [taskInstanceId], in any state. */
    suspend fun containsTask(taskInstanceId: String): Boolean
}

/** How many times an item is tried before it fails for good. */
const val MAX_ATTEMPTS = 3