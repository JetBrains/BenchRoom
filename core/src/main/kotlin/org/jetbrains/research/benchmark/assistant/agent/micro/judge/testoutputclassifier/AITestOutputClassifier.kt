package org.jetbrains.research.benchmark.assistant.agent.micro.judge.testoutputclassifier

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.markdown.markdown
import ai.koog.prompt.params.LLMParams
import ai.koog.prompt.structure.json.JsonStructure
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.runStructuredZeroShotAgent
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.JudgeModel
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutput
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutputClassifier
import org.jetbrains.research.benchmark.assistant.util.testoutput.stripAnsi

internal class AITestOutputClassifier(
    private val handler: EventHandlerConfig.() -> Unit,
    private val executor: PromptExecutor,
    private val judgeModel: JudgeModel,
    val maxRepeat: Int = 3
) : TestOutputClassifier {

    private val logger = LoggerFactory.create(AITestOutputClassifier::class)
    // This model has a very long context length:
    // https://learn.microsoft.com/en-us/azure/ai-foundry/foundry-models/concepts/models-sold-directly-by-azure?tabs=global-standard-aoai%2Cstandard-chat-completions%2Cglobal-standard&pivots=azure-openai#gpt-41-series
    private val model = judgeModel.model

    private val prompt = prompt(
        id = "test-output-classifier-system-prompt",
        params = LLMParams(
            schema = ClassificationResult.structure.schema,
            temperature = judgeModel.temperature
        )
    ) {
        system {
            markdown {
                +"you are an test output classification expert"
                +"The User will provide a full output from a test command"
                +"You need to classify the output as follows:"
                h1("Classification")
                bulleted {
                    item("${TestOutput.PASSING}: if at least one test ran and every test that ran passed.")
                    item("${TestOutput.FAILING}: if the tests run, but fail due to logical problems.")
                    item("${TestOutput.ERROR}: If no tests have run, or the tests throw an error related to a missing class, module, function, attribute, etc")
                }
                h1("${TestOutput.PASSING} requires evidence that tests actually executed")
                +"A successful build is NOT evidence that tests ran. Build tools report success just as happily when every test was skipped, filtered out, or never selected."
                +"Answer ${TestOutput.PASSING} only if the output positively shows tests executing — a run summary, per-test results, or a report of how many tests ran."
                +"If the build succeeded but nothing in the output shows a test executing, answer ${TestOutput.ERROR}."
                bold("Answering ${TestOutput.PASSING} for a build that quietly ran zero tests admits a broken task into the benchmark, which is worse than rejecting a good one.")
            }
        }
    }

    override fun canClassify(testOutput: String): Boolean = true

    override suspend fun classify(testOutput: String): TestOutput {
        // The model gives no reason, so the end of its input is the only way to see what it based a verdict on.
        logger.debug { "Classifying ${testOutput.length} characters of output, its end:\n${testOutput.takeLast(LOGGED_INPUT_TAIL_CHARS)}" }
        val result = runStructuredZeroShotAgent(
            handler, executor, "test-output-classifier", prompt, model,
            agentInput = markdown {
                +"Here is the test output:"
                horizontalRule()
                +truncateTestOutput(stripAnsi(testOutput))
            },
            examples = listOf(
                ClassificationResult(TestOutput.PASSING),
                ClassificationResult(TestOutput.FAILING),
                ClassificationResult(TestOutput.ERROR)
            ),
            maxRetries = maxRepeat,
        )
        logger.debug { "Result: $result" }
        return result?.testOutput ?: TestOutput.UNKNOWN
    }
}


private const val LOGGED_INPUT_TAIL_CHARS = 4_000
private const val MAX_HEAD_CHARS = 50_000
private const val MAX_TAIL_CHARS = 350_000

/**
 * Keeps the start (command, build) and the end (summary of the test runner) of a long output, so it fits the
 * model's context: Bazel can print the whole log of a failing large PHP test suite.
 */
internal fun truncateTestOutput(output: String): String =
    if (output.length <= MAX_HEAD_CHARS + MAX_TAIL_CHARS) output
    else output.take(MAX_HEAD_CHARS) +
        "\n[... ${output.length - MAX_HEAD_CHARS - MAX_TAIL_CHARS} characters omitted ...]\n" +
        output.takeLast(MAX_TAIL_CHARS)

@Serializable
private data class ClassificationResult(
    val testOutput: TestOutput
) {
    companion object {
        val structure = JsonStructure.create<ClassificationResult>(
            examples = listOf(
                ClassificationResult(TestOutput.PASSING),
                ClassificationResult(TestOutput.FAILING),
                ClassificationResult(TestOutput.ERROR)
            )
        )
    }
}