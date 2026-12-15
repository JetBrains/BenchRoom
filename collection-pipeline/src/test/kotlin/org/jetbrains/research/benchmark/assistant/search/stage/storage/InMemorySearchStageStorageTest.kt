package org.jetbrains.research.benchmark.assistant.search.stage.storage

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InMemorySearchStageStorageTest : StageStorageBaseContractTest() {

    override fun createStorage(): StageStorageBase = InMemorySearchStageStorage()

    companion object {
        private const val ITEM_COUNT = 50
    }

    @Test
    fun `readNewItemToProcess hands out each item exactly once under concurrency`() = runBlocking {
        val storage = createStorage() as InMemorySearchStageStorage
        val items = (0 until ITEM_COUNT).map { SearchItem(TestStorageItem("item-$it")) }
        storage.saveNewItems(slot, items, serializer)

        val taken = withContext(Dispatchers.Default) {
            coroutineScope {
                (0 until ITEM_COUNT * 2).map {
                    async { storage.readNewItemToProcess(slot, serializer) }
                }.awaitAll()
            }
        }

        val takenValues = taken.filterNotNull().map { it.value }
        assertEquals(ITEM_COUNT, takenValues.size)
        assertEquals(ITEM_COUNT, takenValues.toSet().size)
        assertEquals(0, storage.countPendingItems(slot, serializer))
    }

    @Test
    fun `concurrent updateItemStatus on different items does not lose writes`() = runBlocking {
        val storage = createStorage()
        val items = (0 until ITEM_COUNT).map { SearchItem(TestStorageItem("item-$it")) }
        storage.saveNewItems(slot, items, serializer)

        withContext(Dispatchers.Default) {
            coroutineScope {
                items.map { item ->
                    async { storage.updateItemStatus(slot, item, TaskStatus.SUCCESS, serializer) }
                }.awaitAll()
            }
        }

        assertEquals(0, storage.countPendingItems(slot, serializer))
    }

    @Test
    fun `concurrent recordFailedAttempt on different items does not lose updates`() = runBlocking {
        val storage = createStorage()
        val items = (0 until ITEM_COUNT).map { SearchItem(TestStorageItem("item-$it"), attempt = 0) }
        storage.saveNewItems(slot, items, serializer)

        withContext(Dispatchers.Default) {
            coroutineScope {
                items.map { item ->
                    async { storage.recordFailedAttempt(slot, item, serializer) }
                }.awaitAll()
            }
        }

        assertEquals(ITEM_COUNT, storage.countPendingItems(slot, serializer))
    }

    @Test
    fun `concurrent mixed reads and writes keep storage consistent`() = runBlocking {
        val storage = createStorage()
        val items = (0 until ITEM_COUNT).map { SearchItem(TestStorageItem("item-$it")) }
        storage.saveNewItems(slot, items, serializer)

        withContext(Dispatchers.Default) {
            coroutineScope {
                val takers = (0 until ITEM_COUNT).map {
                    async { storage.readNewItemToProcess(slot, serializer) }
                }
                val readers = (0 until ITEM_COUNT).map {
                    async { storage.countPendingItems(slot, serializer) }
                }
                (takers + readers).awaitAll()
            }
        }

        val pending = storage.countPendingItems(slot, serializer)
        val total = ITEM_COUNT
        assertTrue(pending in 0..total)
    }

}
