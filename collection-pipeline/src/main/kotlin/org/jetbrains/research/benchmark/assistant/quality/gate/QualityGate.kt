package org.jetbrains.research.benchmark.assistant.quality.gate

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.BenchRoomLogger
import org.jetbrains.research.benchmark.assistant.common.logging.create
import java.nio.file.Path
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask

interface QualityGate {
    val logger: BenchRoomLogger
        get() = LoggerFactory.create(this::class)

    suspend fun checkAndReturnRepairedTask(task: SWETask, copyToDockerfileDir: Path? = null): QualityGateResult
}


data class QualityGateResult(
    val isSatisfied: Boolean,
    val repairedTask: SWETask
)