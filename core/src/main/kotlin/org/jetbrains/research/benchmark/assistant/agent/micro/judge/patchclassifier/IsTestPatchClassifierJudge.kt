package org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier

import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.executor.model.PromptExecutor
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.BinaryCompositeJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.JudgeModel
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels

/**
 * An AI judge that evaluates whether a [FilePatch] is a test.
 */
internal class IsTestPatchClassifierJudge(
    private val handler: EventHandlerConfig.() -> Unit,
    private val executor: PromptExecutor,
    private val judgeModel: JudgeModel
): AIJudge<FilePatch, Boolean> {

    override val id: String = "llm_patch_classifier"
    override suspend fun evaluate(input: FilePatch): Boolean =
        IsTestPatchClassifier(handler, executor, judgeModel).isTest(input)
}

/**
 * Provides a composite judge that aggregates results from multiple classifiers.
 */
internal fun getIsTestPatchClassifierCompositeJudge(
    handler: EventHandlerConfig.() -> Unit,
    executor: PromptExecutor,
    models: List<JudgeModel> = listOf(JudgeModel(BenchRoomModels.GPT4_1MiniWithFallback.llModel))
): BinaryCompositeJudge<FilePatch> =
    BinaryCompositeJudge(models.map { IsTestPatchClassifierJudge(handler, executor, it) })
