package org.jetbrains.research.benchmark.assistant.search.stage.storage

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import org.jetbrains.annotations.TestOnly
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder

abstract class StageStorageBase : SearchStorage {
    protected val mutex = Mutex()

    // Search asks once per candidate, and the slot holds every task with its patches: parsed once,
    // and again only after it gained items. Status updates leave the ids as they are. Guarded by mutex.
    private var taskInstanceIds: Set<String>? = null

    protected abstract suspend fun <T> readAllItemsInSlotInternal(slot: StageDataSlot, serializer: KSerializer<T>): List<SearchItem<T>>
    protected abstract suspend fun <T> rewriteAllItemsInSlotInternal(slot: StageDataSlot, items: List<SearchItem<T>>, serializer: KSerializer<T>)

    @TestOnly
    abstract suspend fun readSavedTasks(): List<SWETask>

    override suspend fun <T> readAllItemsInSlot(slot: StageDataSlot, serializer: KSerializer<T>): List<SearchItem<T>> =
        mutex.withLock { readAllItemsInSlotInternal(slot, serializer) }

    override suspend fun <T> readNewItemToProcess(slot: StageDataSlot, serializer: KSerializer<T>): SearchItem<T>? = mutex.withLock {
        val currentItems = readAllItemsInSlotInternal(slot, serializer)
        val pending = currentItems.firstOrNull { it.status == TaskStatus.PENDING } ?: return@withLock null
        val updated = currentItems.map {
            if (it.value == pending.value) it.copy(status = TaskStatus.RUNNING) else it
        }
        rewriteAllItemsInSlotInternal(slot, updated, serializer)
        pending.copy(status = TaskStatus.RUNNING)
    }

    override suspend fun containsTask(taskInstanceId: String): Boolean = mutex.withLock {
        val ids = taskInstanceIds
            ?: readAllItemsInSlotInternal(StageDataSlot.TASK_INSTANCES, SWETaskBuilder.serializer())
                .mapTo(HashSet()) { it.value.instanceId }
                .also { taskInstanceIds = it }
        taskInstanceId in ids
    }

    override suspend fun <T> countPendingItems(
        slot: StageDataSlot,
        serializer: KSerializer<T>
    ): Int = mutex.withLock {
        val currentItems = readAllItemsInSlotInternal(slot, serializer)
        return currentItems.count { it.status == TaskStatus.PENDING }
    }

    override suspend fun <T> updateItemStatus(
        slot: StageDataSlot,
        item: SearchItem<T>,
        newStatus: TaskStatus,
        serializer: KSerializer<T>,
    ) = mutex.withLock {
        val currentItems = readAllItemsInSlotInternal(slot, serializer)
        val updated = currentItems.map { if (it.value == item.value) it.copy(status = newStatus) else it }
        rewriteAllItemsInSlotInternal(slot, updated, serializer)
    }

    override suspend fun <T> saveNewItems(
        slot: StageDataSlot,
        newItems: List<SearchItem<T>>,
        serializer: KSerializer<T>
    ) = mutex.withLock {
        val currentItems = readAllItemsInSlotInternal(slot, serializer)
        rewriteAllItemsInSlotInternal(slot, currentItems + newItems, serializer)
        if (slot == StageDataSlot.TASK_INSTANCES) taskInstanceIds = null
    }

    override suspend fun <T> replaceItems(
        slot: StageDataSlot,
        newItems: List<SearchItem<T>>,
        serializer: KSerializer<T>,
    ) = mutex.withLock {
        val replaced = newItems.map { it.value }.toSet()
        val currentItems = readAllItemsInSlotInternal(slot, serializer)
        rewriteAllItemsInSlotInternal(slot, currentItems.filterNot { it.value in replaced } + newItems, serializer)
    }

    // Counted from the stored item, which is the one whose tries the slot keeps.
    override suspend fun <T> recordFailedAttempt(slot: StageDataSlot, item: SearchItem<T>, serializer: KSerializer<T>): Boolean =
        mutex.withLock {
            val currentItems = readAllItemsInSlotInternal(slot, serializer)
            val attempts = (currentItems.firstOrNull { it.value == item.value }?.attempt ?: item.attempt) + 1
            val lastAttempt = attempts >= MAX_ATTEMPTS
            val newStatus = if (lastAttempt) TaskStatus.FAILED else TaskStatus.PENDING
            val updated = currentItems.map { if (it.value == item.value) it.copy(status = newStatus, attempt = attempts) else it }
            rewriteAllItemsInSlotInternal(slot, updated, serializer)
            lastAttempt
        }
}
