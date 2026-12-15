package org.jetbrains.research.benchmark.assistant.quality.gate

import java.nio.file.Path
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask


class TestCommandsPresentGate : QualityGate {
    override suspend fun checkAndReturnRepairedTask(task: SWETask, copyToDockerfileDir: Path?): QualityGateResult {
        if (task.tests.failToPass.any { it.executionCommand == null} || task.tests.failToPass.isEmpty()) {
            logger.info { "REJECTED: ${task.instanceId} doesn't contain any fail-to-pass test commands" }
            return QualityGateResult(false, task)
        }
        logger.info { "ACCEPTED: ${task.instanceId} contains fail-to-pass test commands" }
        return QualityGateResult(true, task)
    }
}