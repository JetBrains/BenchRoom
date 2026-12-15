package org.jetbrains.research.benchmark.assistant

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RunType
import kotlin.test.Test
import kotlin.test.assertEquals

class RunTypeResolutionTest {

    @Test
    fun `run type option wins over the legacy flags`() {
        assertEquals(
            RunType.SEARCH,
            resolveRunType(RunType.SEARCH, searchFlag = false, validationFlag = true),
        )
        assertEquals(
            RunType.VALIDATION,
            resolveRunType(RunType.VALIDATION, searchFlag = true, validationFlag = false),
        )
        assertEquals(
            RunType.SEARCH_VALIDATE,
            resolveRunType(RunType.SEARCH_VALIDATE, searchFlag = true, validationFlag = false),
        )
    }

    @Test
    fun `a single legacy flag selects its stage`() {
        assertEquals(
            RunType.SEARCH,
            resolveRunType(runType = null, searchFlag = true, validationFlag = false),
        )
        assertEquals(
            RunType.VALIDATION,
            resolveRunType(runType = null, searchFlag = false, validationFlag = true),
        )
    }

    @Test
    fun `no option and no flag runs both stages`() {
        assertEquals(
            RunType.SEARCH_VALIDATE,
            resolveRunType(runType = null, searchFlag = false, validationFlag = false),
        )
    }

    @Test
    fun `both legacy flags run both stages`() {
        // The pre-run-type behaviour: `--search --validation` enabled both stages rather than
        // being rejected, and a TeamCity build passing both mid-rollout must keep working.
        assertEquals(
            RunType.SEARCH_VALIDATE,
            resolveRunType(runType = null, searchFlag = true, validationFlag = true),
        )
    }
}
