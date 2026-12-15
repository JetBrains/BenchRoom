package org.jetbrains.research.benchmark.assistant.search.stage

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.KSerializer
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.search.stage.storage.InMemorySearchStageStorage
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.statistics.InMemorySearchStatsCollector
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SearchStageStatsTest {

    @Test
    fun `successful run records succeeded and itemsProduced under stage id`() = runBlocking {
        val collector = InMemorySearchStatsCollector()
        val produced = listOf(TestStatsOutput("a"), TestStatsOutput("b"), TestStatsOutput("c"))
        val stage = SuccessfulStage(produced, collector)

        val count = stage.run()

        assertEquals(3, count)
        val stats = collector.snapshot().stages.getValue("SuccessfulStage")
        assertEquals(1, stats.runs)
        assertEquals(1, stats.succeeded)
        assertEquals(0, stats.failed)
        assertEquals(3, stats.itemsProduced)
        assertTrue(stats.totalElapsedMs >= 0)
        assertEquals(emptyMap(), stats.failureReasons)
    }

    @Test
    fun `failed run records failed and bucket by exception class name`() = runBlocking {
        val collector = InMemorySearchStatsCollector()
        val stage = FailingStage(IllegalStateException("boom"), collector)

        val count = stage.run()

        assertEquals(0, count)
        val stats = collector.snapshot().stages.getValue("FailingStage")
        assertEquals(1, stats.runs)
        assertEquals(0, stats.succeeded)
        assertEquals(1, stats.failed)
        assertEquals(0, stats.itemsProduced)
        assertEquals(mapOf("IllegalStateException" to 1), stats.failureReasons)
    }

    @Test
    fun `failed output save leaves the input pending for retry and records a failed run`() = runBlocking {
        val collector = InMemorySearchStatsCollector()
        val local = InMemorySearchStageStorage()
        val input = SearchItem(TestStatsOutput("input"))
        local.saveNewItems(StageDataSlot.REPOSITORIES, listOf(input), TestStatsOutput.serializer())
        val stage = SaveFailingStage(OutputSaveFailingStorage(local), collector)

        val count = stage.run()

        assertEquals(0, count)
        val inputs = local.readAllItemsInSlot(StageDataSlot.REPOSITORIES, TestStatsOutput.serializer())
        assertEquals(listOf(input.copy(status = TaskStatus.PENDING, attempt = 1)), inputs)
        val stats = collector.snapshot().stages.getValue("SaveFailingStage")
        assertEquals(0, stats.succeeded)
        assertEquals(1, stats.failed)
        assertEquals(0, stats.itemsProduced)
        assertEquals(mapOf("IOException" to 1), stats.failureReasons)
    }

    @Test
    fun `failed output save of an input-less stage records a failed run instead of throwing`() = runBlocking {
        val collector = InMemorySearchStatsCollector()
        val storage = OutputSaveFailingStorage(InMemorySearchStageStorage(), failingSlot = StageDataSlot.REPOSITORIES)
        val stage = SuccessfulStage(listOf(TestStatsOutput("a")), collector, storage)

        val count = stage.run()

        assertEquals(0, count)
        val stats = collector.snapshot().stages.getValue("SuccessfulStage")
        assertEquals(0, stats.succeeded)
        assertEquals(1, stats.failed)
        assertEquals(0, stats.itemsProduced)
        assertEquals(mapOf("IOException" to 1), stats.failureReasons)
    }
}

@Serializable
private data class TestStatsOutput(val value: String)

private class SuccessfulStage(
    private val produced: List<TestStatsOutput>,
    statsCollector: InMemorySearchStatsCollector,
    storage: SearchStorage = InMemorySearchStageStorage(),
) : SearchStage<Unit, TestStatsOutput>(storage, statsCollector) {
    override val inputSlot: StageDataSlot? = null
    override val inputItemSerializer = Unit.serializer()
    override val output = SlotOutput(storage, StageDataSlot.REPOSITORIES, TestStatsOutput.serializer())

    override suspend fun process(item: Unit?): ProcessResult<TestStatsOutput> =
        ProcessResult(produced, exception = null)
}

private class FailingStage(
    private val toThrow: Exception,
    statsCollector: InMemorySearchStatsCollector,
) : SearchStage<Unit, TestStatsOutput>(InMemorySearchStageStorage(), statsCollector) {
    override val inputSlot: StageDataSlot? = null
    override val inputItemSerializer = Unit.serializer()
    override val output = SlotOutput(storage, StageDataSlot.REPOSITORIES, TestStatsOutput.serializer())

    override suspend fun process(item: Unit?): ProcessResult<TestStatsOutput> {
        throw toThrow
    }
}

private class OutputSaveFailingStorage(
    private val delegate: InMemorySearchStageStorage,
    private val failingSlot: StageDataSlot = StageDataSlot.PRS,
) : SearchStorage by delegate {
    override suspend fun <T> saveNewItems(
        slot: StageDataSlot,
        newItems: List<SearchItem<T>>,
        serializer: KSerializer<T>,
    ) {
        if (slot == failingSlot) throw IOException("upload failed")
        delegate.saveNewItems(slot, newItems, serializer)
    }
}

private class SaveFailingStage(
    storage: SearchStorage,
    statsCollector: InMemorySearchStatsCollector,
) : SearchStage<TestStatsOutput, TestStatsOutput>(storage, statsCollector) {
    override val inputSlot: StageDataSlot = StageDataSlot.REPOSITORIES
    override val inputItemSerializer = TestStatsOutput.serializer()
    override val output = SlotOutput(storage, StageDataSlot.PRS, TestStatsOutput.serializer())

    override suspend fun process(item: TestStatsOutput?): ProcessResult<TestStatsOutput> =
        ProcessResult(listOf(TestStatsOutput("output")), exception = null)
}
