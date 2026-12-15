package org.jetbrains.research.benchmark.assistant.statistics

import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Path

abstract class WritingStatsCollector<T : ProcessStatistics>(
    protected val writer: StatsWriter<T>,
    protected val outputPath: Path,
) {
    private val writeMutex = Mutex()
    private val logger = LoggerFactory.create(requireNotNull(this::class.qualifiedName))

    protected suspend fun flush(snapshot: T) {
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    writer.write(snapshot, outputPath)
                } catch (e: Exception) {
                    logger.warning(e) { "Failed to write statistics to $outputPath: ${e.message}" }
                }
            }
        }
    }
}

class WritingSearchStatsCollector(
    private val delegate: SearchStatsCollector,
    writer: StatsWriter<SearchStatistics> = SearchStatsWriter,
    outputPath: Path = writer.defaultOutputPath(),
) : WritingStatsCollector<SearchStatistics>(writer, outputPath), SearchStatsCollector by delegate {

    override suspend fun recordStageRun(
        stageId: String,
        succeeded: Boolean,
        itemsProduced: Int,
        elapsedMs: Long,
        failure: Throwable?,
    ) {
        delegate.recordStageRun(stageId, succeeded, itemsProduced, elapsedMs, failure)
        flush(delegate.snapshot())
    }
}

class WritingExecutionStatsCollector(
    private val delegate: ExecutionStatsCollector,
    writer: StatsWriter<ExecutionValidationStatistics> = ExecutionStatsWriter,
    outputPath: Path = writer.defaultOutputPath(),
) : WritingStatsCollector<ExecutionValidationStatistics>(writer, outputPath), ExecutionStatsCollector by delegate {

    override suspend fun recordValidation(instanceId: String, stage: ValidationStage, elapsedMs: Long, result: TaskValidationOutcome) {
        delegate.recordValidation(instanceId, stage, elapsedMs, result)
        flush(delegate.snapshot())
    }

    override suspend fun recordElapsed(stage: ValidationStage, elapsedMs: Long) {
        delegate.recordElapsed(stage, elapsedMs)
        flush(delegate.snapshot())
    }
}
