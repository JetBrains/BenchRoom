package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff.CodeChange
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff.DiffVerdict
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff.FakeDiffJudge
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyCommit
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AIDiffCommitFilterTest {
    private val commitService = mockk<CommitService>()
    private val commit = dummyCommit(message = "Fix NPE in parser\n\nThe tokenizer returned null on empty input.\nAdds a regression test.")

    @Test
    fun `the commit passes on yes and the model sees its subject, body and diff`() = runTest {
        coEvery { commitService.getDiffs(commit) } returns "the diff"
        val judge = FakeDiffJudge(DiffVerdict.Decided(passes = true, reasoning = "fixes a bug"))

        assertTrue(AIDiffCommitFilter(judge, commitService).validate(commit))
        assertEquals(
            CodeChange(
                title = "Fix NPE in parser",
                description = "The tokenizer returned null on empty input.\nAdds a regression test.",
                diff = "the diff",
            ),
            judge.lastInput,
        )
    }

    @Test
    fun `a commit the model fails to judge is rejected`() = runTest {
        coEvery { commitService.getDiffs(commit) } returns "the diff"
        val judge = FakeDiffJudge(DiffVerdict.Decided(passes = true, reasoning = ""), failure = IllegalStateException("gateway 503"))

        assertFalse(AIDiffCommitFilter(judge, commitService).validate(commit))
    }

    @Test
    fun `a rejected credential is not swallowed`() = runTest {
        coEvery { commitService.getDiffs(commit) } returns "the diff"
        val judge = FakeDiffJudge(DiffVerdict.Undecided, failure = CredentialRejectedException("The provider rejected the access token"))

        assertFailsWith<CredentialRejectedException> { AIDiffCommitFilter(judge, commitService).validate(commit) }
    }

    @Test
    fun `a commit without a parseable verdict is rejected`() = runTest {
        coEvery { commitService.getDiffs(commit) } returns "the diff"

        assertFalse(AIDiffCommitFilter(FakeDiffJudge(DiffVerdict.Undecided), commitService).validate(commit))
    }
}
