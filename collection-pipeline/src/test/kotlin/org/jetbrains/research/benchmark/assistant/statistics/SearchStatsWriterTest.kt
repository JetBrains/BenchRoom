package org.jetbrains.research.benchmark.assistant.statistics

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.LocalDateTime
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SearchStatsWriterTest {

    @Test
    fun `write creates the parent directory and serializes the statistics`(@TempDir tmp: Path) {
        val outputPath = tmp.resolve("statistics").resolve("search-statistics.json")
        val statistics = SearchStatistics(
            stages = mapOf(
                "RepoSearchStage" to StageStatistics(
                    runs = 2,
                    succeeded = 2,
                    failed = 0,
                    itemsProduced = 5,
                    totalElapsedMs = 1234,
                    failureReasons = emptyMap(),
                    filters = mapOf(
                        "HasTestFileFilter" to FilterStatistics(
                            accepted = 2,
                            rejected = 1,
                            acceptedItems = listOf("owner/repo#1", "owner/repo#2"),
                            rejectedItems = listOf("owner/repo#3"),
                        ),
                    ),
                ),
            ),
        )

        val written = SearchStatsWriter.write(statistics, outputPath)

        assertEquals(outputPath, written)
        assertTrue(outputPath.toFile().exists())
        val roundTripped = Json.decodeFromString(SearchStatistics.serializer(), outputPath.readText())
        assertEquals(statistics, roundTripped)
    }

    @Test
    fun `defaultOutputPath embeds the timestamp in the filename`() {
        val now = LocalDateTime.of(2026, 5, 8, 17, 32, 15)

        val path = SearchStatsWriter.defaultOutputPath(now)

        assertEquals("search-statistics-2026-05-08_17-32-15.json", path.fileName.toString())
        assertEquals(SearchStatsWriter.statisticsDir, path.parent)
    }

    @Test
    fun `consecutive writes with distinct timestamps produce distinct files`(@TempDir tmp: Path) {
        val first = SearchStatsWriter.defaultOutputPath(LocalDateTime.of(2026, 5, 8, 17, 32, 15))
        val second = SearchStatsWriter.defaultOutputPath(LocalDateTime.of(2026, 5, 8, 17, 32, 16))

        val stageA = StageStatistics(runs = 1, succeeded = 1, failed = 0, itemsProduced = 0, totalElapsedMs = 0, failureReasons = emptyMap(), filters = emptyMap())
        val stageB = StageStatistics(runs = 7, succeeded = 7, failed = 0, itemsProduced = 0, totalElapsedMs = 0, failureReasons = emptyMap(), filters = emptyMap())
        SearchStatsWriter.write(SearchStatistics(stages = mapOf("A" to stageA)), tmp.resolve(first.fileName))
        SearchStatsWriter.write(SearchStatistics(stages = mapOf("B" to stageB)), tmp.resolve(second.fileName))

        assertTrue(tmp.resolve(first.fileName).toFile().exists())
        assertTrue(tmp.resolve(second.fileName).toFile().exists())
    }
}
