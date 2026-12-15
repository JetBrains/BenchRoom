package org.jetbrains.research.benchmark.assistant.statistics

import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationStage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.RejectionReason
import kotlin.test.Test
import kotlin.test.assertEquals

class InMemoryExecutionStatsCollectorTest {

    private val acceptedResult = TaskValidationOutcome.Accepted

    @Test
    fun `accepted validations populate accepted list and totalElapsedMs`() = runBlocking {
        val collector = InMemoryExecutionStatsCollector()

        collector.recordValidation(instanceId = "task-1", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 200, result = acceptedResult)
        collector.recordValidation(instanceId = "task-2", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 350, result = acceptedResult)

        val snapshot = collector.snapshot()
        assertEquals(2, snapshot.attempted)
        assertEquals(2, snapshot.accepted)
        assertEquals(0, snapshot.rejected)
        assertEquals(550, snapshot.totalElapsedMs)
        assertEquals(listOf("task-1", "task-2"), snapshot.acceptedInstances)
        assertEquals(emptyList(), snapshot.rejectedInstances)
        assertEquals(emptyMap(), snapshot.rejectionReasons)
    }

    @Test
    fun `each stage's time is recorded apart, and the total is their sum, without counting the task twice`() = runBlocking {
        val collector = InMemoryExecutionStatsCollector()

        collector.recordElapsed(stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 200)
        collector.recordValidation(instanceId = "task-1", stage = ValidationStage.DOCKERFILE_VALIDATION, elapsedMs = 50, result = acceptedResult)

        val snapshot = collector.snapshot()
        assertEquals(1, snapshot.attempted)
        assertEquals(200, snapshot.executionValidationElapsedMs)
        assertEquals(50, snapshot.dockerfileValidationElapsedMs)
        assertEquals(250, snapshot.totalElapsedMs)
    }

    @Test
    fun `rejected validations record instance ids and reason keys`() = runBlocking {
        val collector = InMemoryExecutionStatsCollector()

        collector.recordValidation(instanceId = "t1", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 0, result = TaskValidationOutcome.Rejected(RejectionReason.TestPatchHasNoTests))
        collector.recordValidation(instanceId = "t2", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 0, result = TaskValidationOutcome.DockerfileValidationFailed("x"))
        collector.recordValidation(instanceId = "t3", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 0, result = TaskValidationOutcome.Rejected(RejectionReason.Timeout))
        collector.recordValidation(instanceId = "t4", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 0, result = TaskValidationOutcome.Rejected(RejectionReason.Unexpected(IllegalStateException("boom"))))

        val s = collector.snapshot()
        assertEquals(4, s.rejected)
        assertEquals(
            listOf(
                RejectedInstance("t1", "test_patch_no_tests"),
                RejectedInstance("t2", "dockerfile_validation_failed"),
                RejectedInstance("t3", "timeout"),
                RejectedInstance("t4", "unexpected:IllegalStateException"),
            ),
            s.rejectedInstances,
        )
        assertEquals(
            mapOf(
                "test_patch_no_tests" to 1,
                "dockerfile_validation_failed" to 1,
                "timeout" to 1,
                "unexpected:IllegalStateException" to 1,
            ),
            s.rejectionReasons,
        )
    }

    @Test
    fun `rejection reasons group identical results and separate distinct ones`() = runBlocking {
        val collector = InMemoryExecutionStatsCollector()

        repeat(3) { i ->
            collector.recordValidation(instanceId = "timeout-$i", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 0, result = TaskValidationOutcome.Rejected(RejectionReason.Timeout))
        }
        repeat(2) { i ->
            collector.recordValidation(
                instanceId = "setup-same-$i",
                stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 0,
                result = TaskValidationOutcome.Rejected(RejectionReason.ProjectSetupFailed("missing-dep")),
            )
        }
        collector.recordValidation(
            instanceId = "setup-other",
            stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 0,
            result = TaskValidationOutcome.Rejected(RejectionReason.ProjectSetupFailed("permission-denied")),
        )

        val s = collector.snapshot()
        assertEquals(6, s.rejected)
        assertEquals(
            mapOf(
                "timeout" to 3,
                "project_setup_failed:missing-dep" to 2,
                "project_setup_failed:permission-denied" to 1,
            ),
            s.rejectionReasons,
        )
    }

    @Test
    fun `mixed accepted and rejected updates produce consistent counts and lists`() = runBlocking {
        val collector = InMemoryExecutionStatsCollector()

        collector.recordValidation(instanceId = "ok-1", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 10, result = acceptedResult)
        collector.recordValidation(instanceId = "bad-1", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 20, result = TaskValidationOutcome.Rejected(RejectionReason.Timeout))
        collector.recordValidation(instanceId = "ok-2", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 30, result = acceptedResult)
        collector.recordValidation(instanceId = "bad-2", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 40, result = TaskValidationOutcome.Rejected(RejectionReason.TestPatchHasNoTests))

        val s = collector.snapshot()
        assertEquals(4, s.attempted)
        assertEquals(2, s.accepted)
        assertEquals(2, s.rejected)
        assertEquals(s.attempted, s.accepted + s.rejected)
        assertEquals(listOf("ok-1", "ok-2"), s.acceptedInstances)
        assertEquals(
            listOf(
                RejectedInstance("bad-1", "timeout"),
                RejectedInstance("bad-2", "test_patch_no_tests"),
            ),
            s.rejectedInstances,
        )
        assertEquals(mapOf("timeout" to 1, "test_patch_no_tests" to 1), s.rejectionReasons)
        assertEquals(100, s.totalElapsedMs)
    }

    @Test
    fun `empty snapshot has zero counts and empty lists`() {
        val snapshot = InMemoryExecutionStatsCollector().snapshot()
        assertEquals(
            ExecutionValidationStatistics(
                attempted = 0,
                accepted = 0,
                rejected = 0,
                totalElapsedMs = 0,
                executionValidationElapsedMs = 0,
                dockerfileValidationElapsedMs = 0,
                imageBakeElapsedMs = 0,
                rejectionReasons = emptyMap(),
                acceptedInstances = emptyList(),
                rejectedInstances = emptyList(),
            ),
            snapshot,
        )
    }

    @Test
    fun `concurrent updates from many workers are not lost`() = runBlocking {
        val collector = InMemoryExecutionStatsCollector()
        val parallelism = 16
        val perWorker = 1_000

        withContext(Dispatchers.Default) {
            (0 until parallelism).map { worker ->
                async {
                    repeat(perWorker) { i ->
                        collector.recordValidation(instanceId = "ok-$worker-$i", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 1, result = acceptedResult)
                        collector.recordValidation(instanceId = "bad-$worker-$i", stage = ValidationStage.EXECUTION_VALIDATION, elapsedMs = 1, result = TaskValidationOutcome.Rejected(RejectionReason.Timeout))
                    }
                }
            }.awaitAll()
        }

        val s = collector.snapshot()
        val expectedEach = parallelism * perWorker
        assertEquals(expectedEach * 2, s.attempted)
        assertEquals(expectedEach, s.accepted)
        assertEquals(expectedEach, s.rejected)
        assertEquals(expectedEach, s.acceptedInstances.size)
        assertEquals(expectedEach, s.rejectedInstances.size)
        assertEquals((expectedEach * 2).toLong(), s.totalElapsedMs)
        assertEquals(mapOf("timeout" to expectedEach), s.rejectionReasons)
    }
}
