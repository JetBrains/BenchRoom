package org.jetbrains.research.benchmark.assistant.orchestrator.model

import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.BuildAttempt
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState.*
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class RunStatusTest {

    @Test
    fun `one successful batch makes the run FINISHED whatever happened to the others`() {
        assertEquals(RunStatus.FINISHED, statusOf("a" to FINISHED, "b" to FAILED, "c" to CANCELED, "d" to UNKNOWN))
    }

    @Test
    fun `a run that is still working says so before anything else`() {
        assertEquals(RunStatus.RUNNING, statusOf("a" to FINISHED, "b" to RUNNING, "c" to QUEUED))
        assertEquals(RunStatus.QUEUED, statusOf("a" to FINISHED, "b" to QUEUED))
    }

    @Test
    fun `without a successful batch a failure outranks a stop`() {
        assertEquals(RunStatus.FAILED, statusOf("a" to FAILED, "b" to CANCELED))
        assertEquals(RunStatus.STOPPED, statusOf("a" to CANCELED, "b" to UNKNOWN))
    }

    @Test
    fun `only the newest build of a batch counts`() {
        val builds = listOf(
            BuildAttempt("a", FINISHED, Instant.parse("2026-10-20T10:00:00Z")),
            BuildAttempt("a", CANCELED, Instant.parse("2026-10-20T11:00:00Z")),
        )

        assertEquals(RunStatus.STOPPED, RunStatus.of(builds))
    }

    @Test
    fun `a run without builds has not started`() {
        assertEquals(RunStatus.NOT_STARTED, RunStatus.of(emptyList()))
    }

    private fun statusOf(vararg batches: Pair<String, BuildState>): RunStatus =
        RunStatus.of(batches.map { (batch, state) -> BuildAttempt(batch, state, Instant.parse("2026-10-20T10:00:00Z")) })
}
