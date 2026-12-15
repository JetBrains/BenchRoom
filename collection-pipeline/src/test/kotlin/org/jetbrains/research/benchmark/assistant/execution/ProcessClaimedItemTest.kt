package org.jetbrains.research.benchmark.assistant.execution

import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.search.stage.SearchItem
import org.jetbrains.research.benchmark.assistant.search.stage.StageDataSlot
import org.jetbrains.research.benchmark.assistant.execution.storage.LocalValidationStorage
import org.jetbrains.research.benchmark.assistant.search.stage.storage.InMemorySearchStageStorage
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ProcessClaimedItemTest {

    private val slot = StageDataSlot.TASK_INSTANCES
    private val serializer = SWETaskBuilder.serializer()
    private val storage = InMemorySearchStageStorage()
    private val validation = LocalValidationStorage(storage)

    @Test
    fun `a failed storage write returns the item to PENDING without spending an attempt and is rethrown`() = runBlocking {
        val claimed = claimItem(attempt = 1)

        assertFailsWith<IOException> {
            processClaimed(claimed) { throw IOException("orchestrator unreachable") }
        }

        assertStored(TaskStatus.PENDING, attempt = 1)
    }

    @Test
    fun `a worker cancelled mid-processing returns its item to PENDING without spending an attempt`() = runBlocking {
        val claimed = claimItem(attempt = 1)
        val processingStarted = CompletableDeferred<Unit>()

        assertFailsWith<IOException> {
            coroutineScope {
                launch {
                    processClaimed(claimed) {
                        processingStarted.complete(Unit)
                        awaitCancellation()
                    }
                }
                processingStarted.await()
                throw IOException("sibling worker lost the orchestrator")
            }
        }

        assertStored(TaskStatus.PENDING, attempt = 1)
    }

    @Test
    fun `a cancelled worker still propagates the cancellation`() = runBlocking {
        val claimed = claimItem(attempt = 0)
        val processingStarted = CompletableDeferred<Unit>()

        val worker = async {
            processClaimed(claimed) {
                processingStarted.complete(Unit)
                awaitCancellation()
            }
        }
        processingStarted.await()
        worker.cancel()

        assertFailsWith<CancellationException> { worker.await() }
        assertStored(TaskStatus.PENDING, attempt = 0)
    }

    private suspend fun processClaimed(item: SearchItem<SWETaskBuilder>, process: suspend () -> Unit) =
        processClaimed(validation, ValidationStage.EXECUTION_VALIDATION, item.value.instanceId, process)

    private suspend fun claimItem(attempt: Int): SearchItem<SWETaskBuilder> {
        val task = SWETaskBuilder(owner = "owner", repoName = "repo", changeId = "1")
        storage.saveNewItems(slot, listOf(SearchItem(task, attempt = attempt)), serializer)
        return requireNotNull(validation.claimForExecutionValidation())
    }

    private suspend fun assertStored(status: TaskStatus, attempt: Int) {
        val stored = storage.readAllItemsInSlot(slot, serializer).single()
        assertEquals(status, stored.status)
        assertEquals(attempt, stored.attempt)
    }
}
