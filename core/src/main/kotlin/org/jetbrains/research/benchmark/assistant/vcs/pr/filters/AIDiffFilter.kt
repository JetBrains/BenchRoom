package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import kotlinx.coroutines.CancellationException
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff.CodeChange
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff.DiffVerdict
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequest

class AIDiffFilter(
    val judge: AIJudge<CodeChange, DiffVerdict>,
    val prService: PRService,
) : PullRequestFilter() {

    override val isExpensive: Boolean
        get() = true

    override suspend fun validate(pr: PullRequest): Boolean {
        val change = CodeChange(title = pr.title, description = pr.body, diff = prService.getDiffs(pr.identifier))
        val verdict = try {
            judge.evaluate(change)
        } catch (e: CancellationException) {
            throw e
        } catch (e: CredentialRejectedException) {
            throw e
        } catch (e: Exception) {
            // Caught here rather than left to safeValidate, which rejects it too, so the log names the PR
            pr.logger.error(e) { "PR ${pr.number} could not be judged by the AI diff filter, rejecting it" }
            DiffVerdict.Undecided
        }
        pr.logger.info { "PR ${pr.number} AI diff filter verdict: $verdict" }
        return verdict.passes
    }
}
