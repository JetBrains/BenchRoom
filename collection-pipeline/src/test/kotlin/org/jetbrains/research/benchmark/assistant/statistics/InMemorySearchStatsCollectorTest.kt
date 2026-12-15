package org.jetbrains.research.benchmark.assistant.statistics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InMemorySearchStatsCollectorTest {

    @Test
    fun `successful runs increment runs, succeeded, and itemsProduced`() = runBlocking {
        val collector = InMemorySearchStatsCollector()

        collector.recordStageRun("RepoSearchStage", succeeded = true, itemsProduced = 3, elapsedMs = 100, failure = null)
        collector.recordStageRun("RepoSearchStage", succeeded = true, itemsProduced = 5, elapsedMs = 200, failure = null)

        val stage = collector.snapshot().stages.getValue("RepoSearchStage")
        assertEquals(2, stage.runs)
        assertEquals(2, stage.succeeded)
        assertEquals(0, stage.failed)
        assertEquals(8, stage.itemsProduced)
        assertEquals(300, stage.totalElapsedMs)
        assertEquals(emptyMap(), stage.failureReasons)
        assertEquals(emptyMap(), stage.filters)
    }

    @Test
    fun `failed runs bucket by failure class and do not increment itemsProduced`() = runBlocking {
        val collector = InMemorySearchStatsCollector()

        collector.recordStageRun("PRSearchStage", succeeded = false, itemsProduced = 0, elapsedMs = 50, failure = IOException())
        collector.recordStageRun("PRSearchStage", succeeded = false, itemsProduced = 0, elapsedMs = 60, failure = IOException())
        collector.recordStageRun("PRSearchStage", succeeded = false, itemsProduced = 0, elapsedMs = 70, failure = TimeoutException())

        val stage = collector.snapshot().stages.getValue("PRSearchStage")
        assertEquals(3, stage.runs)
        assertEquals(0, stage.succeeded)
        assertEquals(3, stage.failed)
        assertEquals(0, stage.itemsProduced)
        assertEquals(180, stage.totalElapsedMs)
        assertEquals(mapOf("IOException" to 2, "TimeoutException" to 1), stage.failureReasons)
    }

    @Test
    fun `null failure class is recorded as Unknown`() = runBlocking {
        val collector = InMemorySearchStatsCollector()

        collector.recordStageRun("X", succeeded = false, itemsProduced = 0, elapsedMs = 0, failure = null)

        val stage = collector.snapshot().stages.getValue("X")
        assertEquals(mapOf("Unknown" to 1), stage.failureReasons)
    }

    @Test
    fun `filter decisions record item ids under their stage and filter`() {
        val collector = InMemorySearchStatsCollector()

        collector.recordFilterDecision("PRSearchStage", "HasTestFileFilter", itemId = "owner/repo#1", accepted = true)
        collector.recordFilterDecision("PRSearchStage", "HasTestFileFilter", itemId = "owner/repo#2", accepted = false)
        collector.recordFilterDecision("PRSearchStage", "HasTestFileFilter", itemId = "owner/repo#3", accepted = false)
        collector.recordFilterDecision("PRSearchStage", "ComplexityFilter", itemId = "owner/repo#1", accepted = true)
        collector.recordFilterDecision("CommitSearchStage", "HasTestFileCommitFilter", itemId = "owner/repo@abc", accepted = true)

        val stages = collector.snapshot().stages
        assertEquals(
            FilterStatistics(
                accepted = 1,
                rejected = 2,
                acceptedItems = listOf("owner/repo#1"),
                rejectedItems = listOf("owner/repo#2", "owner/repo#3"),
            ),
            stages.getValue("PRSearchStage").filters["HasTestFileFilter"],
        )
        assertEquals(
            FilterStatistics(accepted = 1, rejected = 0, acceptedItems = listOf("owner/repo#1"), rejectedItems = emptyList()),
            stages.getValue("PRSearchStage").filters["ComplexityFilter"],
        )
        assertEquals(
            FilterStatistics(accepted = 1, rejected = 0, acceptedItems = listOf("owner/repo@abc"), rejectedItems = emptyList()),
            stages.getValue("CommitSearchStage").filters["HasTestFileCommitFilter"],
        )
    }

    @Test
    fun `snapshot for an empty collector returns empty stages map`() {
        val collector = InMemorySearchStatsCollector()

        val snapshot = collector.snapshot()
        assertEquals(emptyMap(), snapshot.stages)
        assertNull(snapshot.stages["never-seen"])
    }

    @Test
    fun `concurrent updates from many threads are not lost`() = runBlocking {
        val collector = InMemorySearchStatsCollector()
        val parallelism = 16
        val perThread = 1_000

        withContext(Dispatchers.Default) {
            (0 until parallelism).map { worker ->
                async {
                    repeat(perThread) { i ->
                        collector.recordStageRun("S", succeeded = true, itemsProduced = 1, elapsedMs = 1, failure = null)
                        collector.recordFilterDecision("S", "F", itemId = "item-$worker-$i", accepted = true)
                    }
                }
            }.awaitAll()
        }

        val stage = collector.snapshot().stages.getValue("S")
        assertEquals(parallelism * perThread, stage.runs)
        assertEquals(parallelism * perThread, stage.succeeded)
        assertEquals(parallelism * perThread, stage.itemsProduced)
        assertEquals((parallelism * perThread).toLong(), stage.totalElapsedMs)
        assertEquals(parallelism * perThread, stage.filters.getValue("F").accepted)
        assertEquals(parallelism * perThread, stage.filters.getValue("F").acceptedItems.size)
    }
}
