package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff.CodeChange
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff.DiffVerdict
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff.FakeDiffJudge
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AIDiffFilterTest {
    private val prService = mockk<PRService>()
    private val pr = TestDataFactory.dummyPullRequest()

    private fun filter(verdict: DiffVerdict, judge: FakeDiffJudge = FakeDiffJudge(verdict)) = AIDiffFilter(judge, prService)

    @Test
    fun `a PR the model answers yes for passes`() = runTest {
        coEvery { prService.getDiffs(pr.identifier) } returns "diff"

        assertTrue(filter(DiffVerdict.Decided(passes = true, reasoning = "fixes a bug")).validate(pr))
    }

    @Test
    fun `a PR the model answers no for is rejected`() = runTest {
        coEvery { prService.getDiffs(pr.identifier) } returns "diff"

        assertFalse(filter(DiffVerdict.Decided(passes = false, reasoning = "only bumps versions")).validate(pr))
    }

    @Test
    fun `a PR without a parseable verdict is rejected`() = runTest {
        coEvery { prService.getDiffs(pr.identifier) } returns "diff"

        assertFalse(filter(DiffVerdict.Undecided).validate(pr))
    }

    @Test
    fun `a PR the model fails to judge is rejected`() = runTest {
        coEvery { prService.getDiffs(pr.identifier) } returns "diff"
        val judge = FakeDiffJudge(DiffVerdict.Decided(passes = true, reasoning = ""), failure = IllegalStateException("gateway 503"))

        assertFalse(filter(DiffVerdict.Undecided, judge).validate(pr))
    }

    @Test
    fun `a rejected credential is not swallowed`() = runTest {
        coEvery { prService.getDiffs(pr.identifier) } returns "diff"
        val judge = FakeDiffJudge(DiffVerdict.Undecided, failure = CredentialRejectedException("The provider rejected the access token"))

        assertFailsWith<CredentialRejectedException> { filter(DiffVerdict.Undecided, judge).validate(pr) }
    }

    @Test
    fun `cancellation is not swallowed`() = runTest {
        coEvery { prService.getDiffs(pr.identifier) } returns "diff"
        val judge = FakeDiffJudge(DiffVerdict.Undecided, failure = CancellationException("stopped"))

        assertFailsWith<CancellationException> { filter(DiffVerdict.Undecided, judge).validate(pr) }
    }

    @Test
    fun `the model sees the PR title, body and diff`() = runTest {
        coEvery { prService.getDiffs(pr.identifier) } returns "the diff"
        val judge = FakeDiffJudge(DiffVerdict.Decided(passes = true, reasoning = ""))

        filter(DiffVerdict.Undecided, judge).validate(pr)

        assertEquals(CodeChange(title = pr.title, description = pr.body, diff = "the diff"), judge.lastInput)
    }

    @Test
    fun `the filter is expensive`() {
        assertTrue(filter(DiffVerdict.Undecided).isExpensive)
    }
}
