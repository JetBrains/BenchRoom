package org.jetbrains.research.benchmark.assistant.quality

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import ai.koog.prompt.llm.LLMProvider
import org.jetbrains.research.benchmark.assistant.CustomEventHandler
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.testoutputclassifier.FallbackTestOutputClassifier
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.testoutputclassifier.getTestOutputClassifierCompositeJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.problemcontext.AIProblemContextGenerator
import org.jetbrains.research.benchmark.assistant.artifacts.ArtifactManager
import org.jetbrains.research.benchmark.assistant.artifacts.GitArtifactManager
import org.jetbrains.research.benchmark.assistant.util.Const
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MainConfig
import org.jetbrains.research.benchmark.assistant.config.ProblemStatementGateConfig
import org.jetbrains.research.benchmark.assistant.config.QualityGateConfig
import org.jetbrains.research.benchmark.assistant.config.createIssueService
import org.jetbrains.research.benchmark.assistant.config.load
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.quality.gate.AIProblemStatementGenerationGate
import org.jetbrains.research.benchmark.assistant.quality.gate.CommandBaseDynamicTestValidationGate
import org.jetbrains.research.benchmark.assistant.quality.gate.TestCommandsPresentGate
import org.jetbrains.research.benchmark.assistant.quality.gate.TestsPresenceGate
import org.jetbrains.research.benchmark.assistant.tasks.JsonDatasetWriter
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.tasks.extractTasksFromFile
import org.jetbrains.research.benchmark.assistant.util.promptexecutor.createLiteLLMPromptExecutor
import org.jetbrains.research.benchmark.assistant.util.createFileLogger
import org.jetbrains.research.benchmark.assistant.util.testoutput.HeuristicTestOutputClassifier
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutputClassifierWithFallback
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.writeText

private val logger = LoggerFactory.createFileLogger()

private val handler = CustomEventHandler.create()

suspend fun main(args: Array<String>) {
    val datasetPath = Path.of(args.firstOrNull() ?: "${Const.projectRoot}/src/main/resources/dataset/dataset.json")
    val configDir = args.getOrNull(1)?.let { Path.of(it) }
    val qualityGateConfig = QualityGateConfig.load(configDir)
    val mainConfig = MainConfig.load(configDir)
    val executor = createLiteLLMPromptExecutor()

    // Setup artifact management
    val artifactsConfig = mainConfig.artifacts
    val artifactManager: ArtifactManager? = artifactsConfig?.let {
        GitArtifactManager(Path.of(System.getProperty("user.dir")), datasetPath.parent)
    }

    // Pull artifacts before quality gate execution
    artifactManager?.pullArtifacts(artifactsConfig.tag)

    val tasks = extractTasksFromFile<SWETask>(datasetPath)
    DockerContainerService.removeAllPreviousContainers()


    val gates = buildList {
        if (qualityGateConfig.testsPresence) add(TestsPresenceGate())
        if (qualityGateConfig.testCommandsPresent) add(TestCommandsPresentGate())
        if (qualityGateConfig.commandBaseDynamicTestValidation) add(
            CommandBaseDynamicTestValidationGate(
                testOutputClassifier = TestOutputClassifierWithFallback(
                    default = HeuristicTestOutputClassifier(),
                    fallback = FallbackTestOutputClassifier(
                        getTestOutputClassifierCompositeJudge(
                            handler, executor
                        )
                    )
                )
            )
        )
        if (qualityGateConfig.aiProblemStatementGeneration.enabled) add(
            AIProblemStatementGenerationGate(
                handler = handler,
                executor = executor,
                issueService = mainConfig.createIssueService(),
                model = AIProblemContextGenerator.fromModel(
                    model = qualityGateConfig.aiProblemStatementGeneration.getLlmProvider()
                )
            )
        )
    }

    loop@ for (item in tasks) {
        var task = item
        gates.forEach { gate ->
            val checkResult = gate.checkAndReturnRepairedTask(task)
            if (!checkResult.isSatisfied) continue@loop
            task = checkResult.repairedTask
        }

        logger.info { "All gates are passed: ${task.instanceId}" }
        saveValidatedTask(
            datasetPath = datasetPath,
            task = task,
        )

        // Push artifacts after each quality gate run
        artifactManager?.pushArtifacts(
            artifactsConfig.tag,
            "Quality gate passed for task: ${task.instanceId}"
        )
    }

    // Final push after all quality gates
    artifactManager?.pushArtifacts(artifactsConfig.tag, "Quality gate execution completed")
}

/**
 * Saves a validated SWETask to a dataset file.
 *
 * @param datasetPath The path to the original dataset file.
 * @param task The SWETask to be saved.
 */
suspend fun saveValidatedTask(
    datasetPath: Path,
    task: SWETask
) {

    val validatedDatasetPath = datasetPath.resolveSibling(
        datasetPath.fileName.toString().replace(".json", "-validated.json")
    )
    // Create the file with an empty JSON array if it doesn't exist
    if (!validatedDatasetPath.exists()) {
        logger.info { "Creating new validated dataset file at $validatedDatasetPath" }
        validatedDatasetPath.writeText("[]")
    }
    logger.info { "Saving validated task to $validatedDatasetPath" }
    JsonDatasetWriter.write(task, validatedDatasetPath)
}

private val llmProviders: Map<String, LLMProvider> = listOf(
    LLMProvider.Google,
    LLMProvider.OpenAI,
    LLMProvider.Anthropic,
    LLMProvider.Meta,
    LLMProvider.Alibaba,
    LLMProvider.OpenRouter,
    LLMProvider.Ollama,
    LLMProvider.Bedrock,
    LLMProvider.DeepSeek,
).associateBy {
    it.id.lowercase()
}

private fun ProblemStatementGateConfig.getLlmProvider(): LLMProvider {
    return llmProviders[llmProviderId.lowercase()] ?: throw IllegalArgumentException(
        "Unknown LLMProvider: $llmProviderId. Valid values are: ${llmProviders.keys.joinToString(separator = ", ") { it }}"
    )
}