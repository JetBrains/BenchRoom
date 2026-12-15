package org.jetbrains.research.benchmark.assistant.search.stage.storage

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

abstract class StageStorageBaseContractTest {

    protected val slot = StageDataSlot.REPOSITORIES
    protected val serializer = TestStorageItem.serializer()

    abstract fun createStorage(): StageStorageBase

    companion object {
        val ITEM_A = TestStorageItem("a")
        val ITEM_B = TestStorageItem("b")
        private const val CHANGE_ID_1 = "pr-1"
        private const val CHANGE_ID_2 = "pr-2"
        private const val PROBLEM_STATEMENT_INITIAL = "initial"
        private const val PROBLEM_STATEMENT_UPDATED = "updated"
    }

    protected fun buildTask(
        changeId: String = CHANGE_ID_1,
        problemStatement: String = PROBLEM_STATEMENT_INITIAL,
    ): SWETask = SWETaskBuilder(owner = "owner", repoName = "repo", changeId = changeId).apply {
        problemContext = SWETask.ProblemContext(problemStatement = problemStatement, hintsText = null)
        tests = SWETask.Tests(failToPass = emptyList(), passToPass = emptyList())
        repository.commit = "abc"
        repository.url = "https://github.com/owner/repo"
        codeChange.codePatch = ""
        codeChange.testPatch = ""
        codeChange.createdAt = Instant.fromEpochSeconds(0)
        codeChange.resolvingIssueIds = emptyList()
        codeChange.isCommit = false
    }.build()

    @Serializable
    data class TestStorageItem(val name: String)

    @Test
    fun `saveFullTask stores the task and it can be retrieved`() = runBlocking {
        val storage = createStorage()
        val task = buildTask(changeId = CHANGE_ID_1)

        storage.saveFullTask(task)

        val saved = storage.readSavedTasks()
        assertEquals(1, saved.size)
        assertEquals(task.instanceId, saved.first().instanceId)
    }

    @Test
    fun `saveFullTask with the same instanceId replaces the previous one`() = runBlocking {
        val storage = createStorage()

        storage.saveFullTask(buildTask(changeId = CHANGE_ID_1, problemStatement = PROBLEM_STATEMENT_INITIAL))
        storage.saveFullTask(buildTask(changeId = CHANGE_ID_1, problemStatement = PROBLEM_STATEMENT_UPDATED))

        val saved = storage.readSavedTasks()
        assertEquals(1, saved.size)
        assertEquals(PROBLEM_STATEMENT_UPDATED, saved.first().problemContext.problemStatement)
    }

    @Test
    fun `saveFullTask with different instanceIds keeps all tasks`() = runBlocking {
        val storage = createStorage()

        storage.saveFullTask(buildTask(changeId = CHANGE_ID_1))
        storage.saveFullTask(buildTask(changeId = CHANGE_ID_2))

        val saved = storage.readSavedTasks()
        assertEquals(2, saved.size)
        assertEquals(
            setOf("owner_repo-$CHANGE_ID_1", "owner_repo-$CHANGE_ID_2"),
            saved.map { it.instanceId }.toSet(),
        )
    }

    @Test
    fun `saveNewItems adds items and countPendingItems reflects them`() = runBlocking {
        val storage = createStorage()
        val expectedItems = listOf(SearchItem(ITEM_A), SearchItem(ITEM_B))
        storage.saveNewItems(slot, expectedItems, serializer)

        assertEquals(2, storage.countPendingItems(slot, serializer))
        assertEquals(expectedItems, storage.readAllItemsInSlot(slot, serializer))
    }

    @Test
    fun `saveNewItems adds items to PRS slot`() = runBlocking {
        val storage = createStorage()
        val expectedItems = listOf(SearchItem(ITEM_A), SearchItem(ITEM_B))
        storage.saveNewItems(StageDataSlot.PRS, expectedItems, serializer)

        assertEquals(2, storage.countPendingItems(StageDataSlot.PRS, serializer))
        assertEquals(expectedItems, storage.readAllItemsInSlot(StageDataSlot.PRS, serializer))
    }

    @Test
    fun `saveNewItems adds items to COMMITS slot`() = runBlocking {
        val storage = createStorage()
        val expectedItems = listOf(SearchItem(ITEM_A))
        storage.saveNewItems(StageDataSlot.COMMITS, expectedItems, serializer)

        assertEquals(1, storage.countPendingItems(StageDataSlot.COMMITS, serializer))
        assertEquals(expectedItems, storage.readAllItemsInSlot(StageDataSlot.COMMITS, serializer))
    }

    @Test
    fun `saveNewItems appends to existing items`() = runBlocking {
        val storage = createStorage()
        storage.saveNewItems(slot, listOf(SearchItem(ITEM_A)), serializer)
        storage.saveNewItems(slot, listOf(SearchItem(ITEM_B)), serializer)

        assertEquals(2, storage.countPendingItems(slot, serializer))
    }

    @Test
    fun `countPendingItems returns zero when slot is empty`() = runBlocking {
        val storage = createStorage()
        assertEquals(0, storage.countPendingItems(slot, serializer))
    }

    @Test
    fun `countPendingItems excludes non-pending items`() = runBlocking {
        val storage = createStorage()
        storage.saveNewItems(
            slot,
            listOf(
                SearchItem(ITEM_A, status = TaskStatus.RUNNING),
                SearchItem(ITEM_B, status = TaskStatus.SUCCESS),
            ),
            serializer,
        )

        assertEquals(0, storage.countPendingItems(slot, serializer))
    }

    @Test
    fun `readNewItemToProcess returns null when slot is empty`() = runBlocking {
        val storage = createStorage()
        assertNull(storage.readNewItemToProcess(slot, serializer))
    }

    @Test
    fun `readNewItemToProcess returns null when no pending items exist`() = runBlocking {
        val storage = createStorage()
        storage.saveNewItems(slot, listOf(SearchItem(ITEM_A, status = TaskStatus.SUCCESS)), serializer)

        assertNull(storage.readNewItemToProcess(slot, serializer))
    }

    @Test
    fun `readNewItemToProcess returns the first pending item marked as RUNNING`() = runBlocking {
        val storage = createStorage()
        storage.saveNewItems(slot, listOf(SearchItem(ITEM_A), SearchItem(ITEM_B)), serializer)

        val item = storage.readNewItemToProcess(slot, serializer)

        assertNotNull(item)
        assertEquals(ITEM_A, item.value)
        assertEquals(TaskStatus.RUNNING, item.status)
    }

    @Test
    fun `readNewItemToProcess decrements pending count by one`() = runBlocking {
        val storage = createStorage()
        storage.saveNewItems(slot, listOf(SearchItem(ITEM_A), SearchItem(ITEM_B)), serializer)

        storage.readNewItemToProcess(slot, serializer)

        assertEquals(1, storage.countPendingItems(slot, serializer))
    }

    @Test
    fun `updateItemStatus to SUCCESS removes item from pending count`() = runBlocking {
        val storage = createStorage()
        val item = SearchItem(ITEM_A)
        storage.saveNewItems(slot, listOf(item, SearchItem(ITEM_B)), serializer)

        storage.updateItemStatus(slot, item, TaskStatus.SUCCESS, serializer)

        assertEquals(1, storage.countPendingItems(slot, serializer))
    }

    @Test
    fun `updateItemStatus to SUCCESS on last pending item leaves count at zero`() = runBlocking {
        val storage = createStorage()
        val item = SearchItem(ITEM_A)
        storage.saveNewItems(slot, listOf(item), serializer)

        storage.updateItemStatus(slot, item, TaskStatus.SUCCESS, serializer)

        assertEquals(0, storage.countPendingItems(slot, serializer))
        assertNull(storage.readNewItemToProcess(slot, serializer))
    }

    @Test
    fun `recordFailedAttempt keeps the item PENDING while it has tries left`() = runBlocking {
        val storage = createStorage()
        val item = SearchItem(ITEM_A, attempt = 0)
        storage.saveNewItems(slot, listOf(item), serializer)

        val lastAttempt = storage.recordFailedAttempt(slot, item, serializer)

        assertFalse(lastAttempt)
        assertEquals(1, storage.countPendingItems(slot, serializer))
    }

    @Test
    fun `recordFailedAttempt marks the item FAILED after its last try`() = runBlocking {
        val storage = createStorage()
        val item = SearchItem(ITEM_A, attempt = 2)
        storage.saveNewItems(slot, listOf(item), serializer)

        val lastAttempt = storage.recordFailedAttempt(slot, item, serializer)

        assertTrue(lastAttempt)
        assertEquals(0, storage.countPendingItems(slot, serializer))
        assertNull(storage.readNewItemToProcess(slot, serializer))
    }

    @Test
    fun `containsTask holds a task whatever state validation has it in`() = runBlocking {
        val storage = createStorage()
        val task = SearchItem(SWETaskBuilder(owner = "owner", repoName = "repo", changeId = CHANGE_ID_1))
        storage.saveNewItems(StageDataSlot.TASK_INSTANCES, listOf(task), SWETaskBuilder.serializer())
        storage.updateItemStatus(StageDataSlot.TASK_INSTANCES, task, TaskStatus.FAILED, SWETaskBuilder.serializer())

        assertTrue(storage.containsTask(task.value.instanceId))
    }

    @Test
    fun `containsTask does not hold a task search never found`() = runBlocking {
        val storage = createStorage()
        val found = SWETaskBuilder(owner = "owner", repoName = "repo", changeId = CHANGE_ID_1)
        storage.saveNewItems(StageDataSlot.TASK_INSTANCES, listOf(SearchItem(found)), SWETaskBuilder.serializer())

        assertFalse(storage.containsTask(SWETaskBuilder(owner = "owner", repoName = "repo", changeId = CHANGE_ID_2).instanceId))
    }

    @Test
    fun `containsTask holds a task search found after it was first asked`() = runBlocking {
        val storage = createStorage()
        val foundLater = SWETaskBuilder(owner = "owner", repoName = "repo", changeId = CHANGE_ID_2)
        assertFalse(storage.containsTask(foundLater.instanceId))

        storage.saveNewItems(StageDataSlot.TASK_INSTANCES, listOf(SearchItem(foundLater)), SWETaskBuilder.serializer())

        assertTrue(storage.containsTask(foundLater.instanceId))
    }
}
