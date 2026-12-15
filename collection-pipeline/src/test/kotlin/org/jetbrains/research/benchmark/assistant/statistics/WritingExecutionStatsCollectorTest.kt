package org.jetbrains.research.benchmark.assistant.statistics

import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.RejectionReason
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WritingExecutionStatsCollectorTest {

    private val acceptedResult = TaskValidationOutcome.Accepted

    @Test
    fun `recordValidation writes the current snapshot to the output path`(@TempDir tmp: Path) = runBlocking {
        val outputPath = tmp.resolve("execution-statistics.json")
        val collector = WritingExecutionStatsCollector(
            delegate = InMemoryExecutionStatsCollector(),
            outputPath = outputPath,
        )

        collector.recordValidation(instanceId = "task-1", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 200, result = acceptedResult)

        assertTrue(outputPath.toFile().exists())
        val written = Json.decodeFromString(ExecutionValidationStatistics.serializer(), outputPath.readText())
        assertEquals(1, written.attempted)
        assertEquals(1, written.accepted)
        assertEquals(listOf("task-1"), written.acceptedInstances)
    }

    @Test
    fun `subsequent recordValidation calls overwrite the same file with the latest snapshot`(@TempDir tmp: Path) = runBlocking {
        val outputPath = tmp.resolve("execution-statistics.json")
        val collector = WritingExecutionStatsCollector(
            delegate = InMemoryExecutionStatsCollector(),
            outputPath = outputPath,
        )

        collector.recordValidation(instanceId = "ok-1", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 10, result = acceptedResult)
        collector.recordValidation(instanceId = "bad-1", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 20, result = TaskValidationOutcome.Rejected(RejectionReason.Timeout))
        collector.recordValidation(instanceId = "ok-2", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 30, result = acceptedResult)

        val written = Json.decodeFromString(ExecutionValidationStatistics.serializer(), outputPath.readText())
        assertEquals(3, written.attempted)
        assertEquals(2, written.accepted)
        assertEquals(1, written.rejected)
        assertEquals(listOf("ok-1", "ok-2"), written.acceptedInstances)
        assertEquals(60, written.totalElapsedMs)
    }
}
