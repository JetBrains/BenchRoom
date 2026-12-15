package org.jetbrains.research.benchmark.assistant.statistics

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WritingSearchStatsCollectorTest {

    @Test
    fun `recordStageRun writes the current snapshot to the output path`(@TempDir tmp: Path) = runBlocking {
        val outputPath = tmp.resolve("search-statistics.json")
        val collector = WritingSearchStatsCollector(
            delegate = InMemorySearchStatsCollector(),
            outputPath = outputPath,
        )

        collector.recordStageRun(
            stageId = "RepoSearchStage",
            succeeded = true,
            itemsProduced = 3,
            elapsedMs = 100,
            failure = null,
        )

        assertTrue(outputPath.exists())
        val written = Json.decodeFromString(SearchStatistics.serializer(), outputPath.readText())
        val stage = written.stages.getValue("RepoSearchStage")
        assertEquals(1, stage.runs)
        assertEquals(3, stage.itemsProduced)
    }

    @Test
    fun `subsequent recordStageRun calls overwrite the same file with the latest snapshot`(@TempDir tmp: Path) = runBlocking {
        val outputPath = tmp.resolve("search-statistics.json")
        val collector = WritingSearchStatsCollector(
            delegate = InMemorySearchStatsCollector(),
            outputPath = outputPath,
        )

        collector.recordStageRun("S", succeeded = true, itemsProduced = 1, elapsedMs = 10, failure = null)
        collector.recordStageRun("S", succeeded = true, itemsProduced = 2, elapsedMs = 20, failure = null)
        collector.recordStageRun("S", succeeded = false, itemsProduced = 0, elapsedMs = 5, failure = IOException())

        val written = Json.decodeFromString(SearchStatistics.serializer(), outputPath.readText())
        val stage = written.stages.getValue("S")
        assertEquals(3, stage.runs)
        assertEquals(2, stage.succeeded)
        assertEquals(1, stage.failed)
        assertEquals(3, stage.itemsProduced)
        assertEquals(35, stage.totalElapsedMs)
        assertEquals(mapOf("IOException" to 1), stage.failureReasons)
    }

    @Test
    fun `recordStageRun snapshot includes filter decisions recorded before it`(@TempDir tmp: Path) = runBlocking {
        val outputPath = tmp.resolve("search-statistics.json")
        val collector = WritingSearchStatsCollector(
            delegate = InMemorySearchStatsCollector(),
            outputPath = outputPath,
        )

        collector.recordFilterDecision("S", "F", itemId = "a", accepted = true)
        collector.recordFilterDecision("S", "F", itemId = "b", accepted = false)
        assertFalse(outputPath.exists())

        collector.recordStageRun("S", succeeded = true, itemsProduced = 1, elapsedMs = 0, failure = null)

        val written = Json.decodeFromString(SearchStatistics.serializer(), outputPath.readText())
        val filter = written.stages.getValue("S").filters.getValue("F")
        assertEquals(listOf("a"), filter.acceptedItems)
        assertEquals(listOf("b"), filter.rejectedItems)
    }

    @Test
    fun `recordFilterDecision alone does not write to disk`(@TempDir tmp: Path) {
        val outputPath = tmp.resolve("search-statistics.json")
        val collector = WritingSearchStatsCollector(
            delegate = InMemorySearchStatsCollector(),
            outputPath = outputPath,
        )

        collector.recordFilterDecision("S", "F", itemId = "a", accepted = true)
        collector.recordFilterDecision("S", "F", itemId = "b", accepted = false)

        assertFalse(outputPath.exists())
    }
}
