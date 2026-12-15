package org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchvalidator

import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.executor.model.PromptExecutor
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.BinaryCompositeJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.JudgeModel
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels

internal class PatchValidatorJudge(
    private val handler: EventHandlerConfig.() -> Unit,
    private val executor: PromptExecutor,
    val judgeModel: JudgeModel
) : AIJudge<String, Boolean> {

    override val id: String = "patch_validator_judge"
    override suspend fun evaluate(input: String): Boolean =
        PatchValidator(handler, executor, judgeModel).validatePatch(input)
}

fun getPatchValidatorCompositeJudge(
    handler: EventHandlerConfig.() -> Unit,
    executor: PromptExecutor,
    models: List<JudgeModel> =
        listOf(
            JudgeModel(BenchRoomModels.GPT5WithFallback.llModel),
        )
): BinaryCompositeJudge<String> =
    BinaryCompositeJudge(
        models.map { PatchValidatorJudge(handler, executor, it) }
    )