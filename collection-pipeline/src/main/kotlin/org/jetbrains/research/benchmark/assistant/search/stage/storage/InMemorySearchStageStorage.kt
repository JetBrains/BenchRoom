package org.jetbrains.research.benchmark.assistant.search.stage.storage

import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import org.jetbrains.annotations.TestOnly
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask

class InMemorySearchStageStorage : StageStorageBase() {

    private val store: MutableMap<StageDataSlot, List<SearchItem<*>>> = mutableMapOf()
    private val savedTasks: MutableList<SWETask> = mutableListOf()

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T> readAllItemsInSlotInternal(
        slot: StageDataSlot,
        serializer: KSerializer<T>
    ): List<SearchItem<T>> {
        return (store[slot] as List<SearchItem<T>>?) ?: emptyList()
    }

    override suspend fun <T> rewriteAllItemsInSlotInternal(
        slot: StageDataSlot,
        items: List<SearchItem<T>>,
        serializer: KSerializer<T>
    ) {
        store[slot] = items
    }

    override suspend fun saveFullTask(task: SWETask) {
        mutex.withLock {
            savedTasks.removeIf { it.instanceId == task.instanceId }
            savedTasks.add(task)
        }
    }

    @TestOnly
    override suspend fun readSavedTasks(): List<SWETask> = savedTasks.toList()
}
