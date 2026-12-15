package org.jetbrains.research.benchmark.assistant.statistics

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.LocalDateTime
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExecutionStatsWriterTest {

    @Test
    fun `write creates the parent directory and serializes the statistics`(@TempDir tmp: Path) {
        val outputPath = tmp.resolve("statistics").resolve("execution-statistics.json")
        val statistics = ExecutionValidationStatistics(
            attempted = 5,
            accepted = 3,
            rejected = 2,
            totalElapsedMs = 12445,
            executionValidationElapsedMs = 12000,
            dockerfileValidationElapsedMs = 345,
            imageBakeElapsedMs = 100,
            rejectionReasons = mapOf("agent_rejected" to 1, "timeout" to 1),
            acceptedInstances = listOf("task-1", "task-2", "task-3"),
            rejectedInstances = listOf(
                RejectedInstance("task-4", "agent_rejected"),
                RejectedInstance("task-5", "timeout"),
            ),
        )

        val written = ExecutionStatsWriter.write(statistics, outputPath)

        assertEquals(outputPath, written)
        assertTrue(outputPath.toFile().exists())
        val roundTripped = Json.decodeFromString(ExecutionValidationStatistics.serializer(), outputPath.readText())
        assertEquals(statistics, roundTripped)
    }

    @Test
    fun `defaultOutputPath embeds the timestamp in the filename`() {
        val now = LocalDateTime.of(2026, 5, 8, 17, 32, 15)

        val path = ExecutionStatsWriter.defaultOutputPath(now)

        assertEquals("execution-statistics-2026-05-08_17-32-15.json", path.fileName.toString())
        assertEquals(ExecutionStatsWriter.statisticsDir, path.parent)
    }
}
