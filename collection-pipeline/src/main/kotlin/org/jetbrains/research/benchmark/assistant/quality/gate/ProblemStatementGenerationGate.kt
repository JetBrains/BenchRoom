package org.jetbrains.research.benchmark.assistant.quality.gate

import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import org.jetbrains.research.benchmark.assistant.agent.micro.problemcontext.AIProblemContextGenerator
import org.jetbrains.research.benchmark.assistant.agent.micro.problemcontext.ClassicalProblemContextGenerator
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.vcs.issue.IssueService
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.GitHubIssueService
import org.jetbrains.research.benchmark.assistant.vcs.repository.CachedRepoService
import org.jetbrains.research.benchmark.assistant.vcs.provider.github.GitHubRepoService
import java.nio.file.Path

class AIProblemStatementGenerationGate(
    private val handler: EventHandlerConfig.() -> Unit,
    private val executor: PromptExecutor,
    private val issueService: IssueService = GitHubIssueService(),
    private val model: LLModel = AIProblemContextGenerator.fromModel(LLMProvider.Anthropic)
) : QualityGate {
    override suspend fun checkAndReturnRepairedTask(
        task: SWETask,
        copyToDockerfileDir: Path?
    ): QualityGateResult {
        logger.info { "Generating problem context for task ${task.instanceId} using model ${model.id}." }
        if (task.repository.url == null) {
            logger.info { "REJECTED: ${task.instanceId} doesn't contain repository url! so we can't generate problem statement" }
            return QualityGateResult(false, task)
        }

        val repoService = CachedRepoService(GitHubRepoService(issueService))

        val generatedProblemContext =
            AIProblemContextGenerator(
                handler = handler,
                executor = executor,
                codePatch = task.codeChange.codePatch,
                testPatch = task.codeChange.testPatch,
                repoService = repoService,
                model = model,
                classicalProblemContextGenerator = ClassicalProblemContextGenerator()
            ).generateFromClassicalProblemContext(
                classicalProblemContext = task.problemContext,
                owner = task.repository.owner,
                repoName = task.repository.name,
                baseCommitSha = task.repository.commit,
            )

        val newTask =
            createTaskWithNewProblemStatement(
                task = task,
                newProblemContext = generatedProblemContext
            )

        return QualityGateResult(true, newTask)
    }

    private fun createTaskWithNewProblemStatement(
        task: SWETask,
        newProblemContext: SWETask.ProblemContext
    ) = SWETask(
        instanceId = task.instanceId,
        problemContext = newProblemContext,
        repository = task.repository,
        codeChange = task.codeChange,
        tests = task.tests,
        unknownEntries = task.unknownEntries
    )
}

