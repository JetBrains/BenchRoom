package org.jetbrains.research.benchmark.assistant.vcs.commit.filters

import kotlinx.coroutines.CancellationException
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff.CodeChange
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff.DiffVerdict
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.commit.CommitService

class AIDiffCommitFilter(
    val judge: AIJudge<CodeChange, DiffVerdict>,
    val commitService: CommitService,
) : CommitFilter() {

    override val isExpensive: Boolean
        get() = true

    override suspend fun validate(commit: Commit): Boolean {
        val change = CodeChange(title = commit.title, description = commit.description, diff = commitService.getDiffs(commit))
        val verdict = try {
            judge.evaluate(change)
        } catch (e: CancellationException) {
            throw e
        } catch (e: CredentialRejectedException) {
            throw e
        } catch (e: Exception) {
            // Caught here rather than left to safeValidate, which rejects it too, so the log names the commit
            commit.logger.error(e) { "Commit ${commit.sha} could not be judged by the AI diff filter, rejecting it" }
            DiffVerdict.Undecided
        }
        commit.logger.info { "Commit ${commit.sha} AI diff filter verdict: $verdict" }
        return verdict.passes
    }
}
