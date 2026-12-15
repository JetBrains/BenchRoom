package org.jetbrains.research.benchmark.assistant.search.stage

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.search.stage.storage.InMemorySearchStageStorage
import org.jetbrains.research.benchmark.assistant.statistics.NoopSearchStatsCollector
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.vcs.exceptions.RateLimitExceededException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class SearchStageTest {

    private val expectedResult = listOf(TestOutput("success"))

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `handles rate limit exception with delay`() = runTest {
        val delayStartTime = Clock.System.now()
        val retryAt = delayStartTime + 1.minutes
        val exception = RateLimitExceededException(retryAt)

        val stage = TestSearchStage(expectedResult, exception)

        val deferred = async {
            stage.safeProcess(TestInput("test"))
        }

        advanceTimeBy(30.seconds)
        assertFalse(deferred.isCompleted, "Should wait for rate limit reset")
        advanceTimeBy(1.minutes)
        assertTrue(deferred.isCompleted, "Should continue after rate limit reset")

        val result = deferred.await()

        assertEquals(expectedResult, result)
    }

    @Test
    fun `a rejected credential stops the search instead of being retried`() = runTest {
        val stage = CredentialRejectingStage()

        assertFailsWith<CredentialRejectedException> { stage.run() }
    }
}

private class CredentialRejectingStage : SearchStage<TestInput, TestOutput>(InMemorySearchStageStorage(), NoopSearchStatsCollector) {
    override val inputSlot: StageDataSlot? = null
    override val inputItemSerializer = TestInput.serializer()
    override val output = SlotOutput(storage, StageDataSlot.REPOSITORIES, TestOutput.serializer())

    override suspend fun process(item: TestInput?): ProcessResult<TestOutput> =
        throw CredentialRejectedException("GitHub rejected the GitHub token")
}

private class TestSearchStage(
    private val result: List<TestOutput>,
    private val exception: RateLimitExceededException
) : SearchStage<TestInput, TestOutput>(InMemorySearchStageStorage(), NoopSearchStatsCollector) {
    override val inputSlot: StageDataSlot? = null
    override val inputItemSerializer = TestInput.serializer()
    override val output = SlotOutput(storage, StageDataSlot.REPOSITORIES, TestOutput.serializer())

    override suspend fun process(item: TestInput?): ProcessResult<TestOutput> {
        return ProcessResult(
            items = result,
            exception = exception,
        )
    }
}

@Serializable
private data class TestInput(val value: String)

@Serializable
private data class TestOutput(val result: String)
