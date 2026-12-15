package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.markdown.markdown
import org.jetbrains.research.benchmark.assistant.agent.micro.TestSuitePathExtractor
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy
import org.jetbrains.research.benchmark.assistant.docker.DockerContainer
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import org.jetbrains.research.benchmark.assistant.tools.DockerCommandExecutor
import org.jetbrains.research.benchmark.assistant.tools.ThinkTool
import org.jetbrains.research.benchmark.assistant.util.ProjectLanguageDetector
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels
import org.jetbrains.research.benchmark.assistant.util.testoutput.BazelTestCaseResults
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutputClassifier


interface ExecutionValidationAgent {
    suspend fun execute(
        container: DockerContainer,
        taskBuilder: SWETaskBuilder,
        setupCommands: Map<String, List<String>>?
    ): ExecutionValidationAgentResult
}

class ExecutionValidationAgentImpl(
    private val handler: EventHandlerConfig.() -> Unit,
    private val executor: PromptExecutor,
    private val testSuitePathExtractor: TestSuitePathExtractor,
    val testOutputClassifier: TestOutputClassifier,
    private val validationStrategy: ValidationStrategy,
    /** Bazel's test log directory: F2P / P2P per test method (see [BazelTestCaseResults]); null keeps one entry per suite. */
    private val bazelTestlogs: String? = null,
): ExecutionValidationAgent {

    private val model = BenchRoomModels.Sonnet4_5.llModel

    private val prompt: Prompt = prompt(id = NAME) {
        system("You are an expert software engineer with specialization in software testing")
    }

    override suspend fun execute(
        container: DockerContainer,
        taskBuilder: SWETaskBuilder,
        setupCommands: Map<String, List<String>>?
    ): ExecutionValidationAgentResult {
        val workingDirectory = container.baseImage.getWorkingDirectory()
        val restrictedFiles = taskBuilder.codeChange.modifiedFiles()
        val dockerCommandExecutorTool = DockerCommandExecutor(container, restrictedFiles = restrictedFiles)

        val tools = ToolRegistry {
            tool(dockerCommandExecutorTool)
            tool(ThinkTool)
        }

        val strategy = when (validationStrategy) {
            ValidationStrategy.SWE_BENCH -> executionValidationStrategy(
                id = NAME,
                container = container,
                taskBuilder = taskBuilder,
                agentExplanation = container.baseImage.agentExplanation,
                testSuitePathExtractor = testSuitePathExtractor,
                testOutputClassifier = testOutputClassifier,
                providedSetupCommands = setupCommands,
                projectLanguageDetector = ProjectLanguageDetector(),
                testMethodSplitting = bazelTestlogs?.let { BazelTestMethodSplitting(BazelTestCaseResults(it)) } ?: NoTestMethodSplitting,
            )

            ValidationStrategy.BUILDABLE_CHECK -> buildableCheckValidationStrategy(
                id = NAME,
                container = container,
                taskBuilder = taskBuilder,
                agentExplanation = container.baseImage.agentExplanation,
                providedSetupCommands = setupCommands,
            )
        }

        return runFunctionalAgent(
            handler = handler,
            executor = executor,
            tools = tools,
            prompt = prompt,
            strategy = strategy,
            model = model,
            agentName = NAME,
            agentInput = markdown {
                val versionSuffix = taskBuilder.repository.version?.let { ", version: $it" } ?: ""
                +"You need to work with the following repository: ${taskBuilder.repository.fullName}$versionSuffix."
                +"The project is under $workingDirectory"
            },
        )
    }

    companion object {
        private const val NAME = "execution-validation-agent"
    }
}
