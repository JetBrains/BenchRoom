package org.jetbrains.research.benchmark.assistant.agent.micro.judge.testoutputclassifier

import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.executor.model.PromptExecutor
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.CompositeJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.JudgeModel
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.JudgeResult
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels
import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutput

internal class TestOutputClassifierJudge(
    private val handler: EventHandlerConfig.() -> Unit,
    private val executor: PromptExecutor,
    private val judgeModel: JudgeModel
) : AIJudge<String, TestOutput> {

    override val id: String = "test_output_classifier_judge"
    override suspend fun evaluate(input: String): TestOutput =
        AITestOutputClassifier(handler, executor, judgeModel).classify(input)
}

/**
 * A specialised composite judge that aggregates results from multiple test-output classifiers.
 *
 * The aggregation checks whether all test outputs are the same.  If yes, they are aggregated into a single result.
 * Otherwise, the result is set to [TestOutput.UNKNOWN].
 */
class TestOutputClassifierCompositeJudge(
    judges: List<AIJudge<String, TestOutput>>
) : CompositeJudge<String, TestOutput>(judges) {
    override val id: String = "test_output_classifier_composite_judge"
    override suspend fun aggregate(input: String, results: List<JudgeResult<TestOutput>>): TestOutput {
        val distinctResults = results.map { it.result }.distinct()
        return if (distinctResults.size == 1) distinctResults.first() else TestOutput.UNKNOWN
    }
}

fun getTestOutputClassifierCompositeJudge(
    handler: EventHandlerConfig.() -> Unit,
    executor: PromptExecutor,
    models: List<JudgeModel> = listOf(JudgeModel(BenchRoomModels.GPT4_1.llModel))
): TestOutputClassifierCompositeJudge =
    TestOutputClassifierCompositeJudge(models.map { TestOutputClassifierJudge(handler, executor, it) })