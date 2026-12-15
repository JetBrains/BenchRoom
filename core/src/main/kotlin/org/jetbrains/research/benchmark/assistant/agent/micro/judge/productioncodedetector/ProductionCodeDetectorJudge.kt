package org.jetbrains.research.benchmark.assistant.agent.micro.judge.productioncodedetector

import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.executor.model.PromptExecutor
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.BinaryCompositeJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.JudgeModel
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository

internal class ProductionCodeDetectorJudge(
    private val handler: EventHandlerConfig.() -> Unit,
    private val executor: PromptExecutor,
    val judgeModel: JudgeModel
) : AIJudge<Repository, Boolean> {

    override val id: String = "production_code_detector_judge"
    override suspend fun evaluate(input: Repository): Boolean =
        ProductionCodeDetector(handler, executor, judgeModel).containsProductionCode(
            repoOwner = input.owner,
            repoName = input.name,
            repoDescription = input.description
        )
}

fun getProductionCodeDetectorCompositeJudge(
    handler: EventHandlerConfig.() -> Unit,
    executor: PromptExecutor,
    models: List<JudgeModel> = listOf(JudgeModel(BenchRoomModels.GPT4_1MiniWithFallback.llModel))
): BinaryCompositeJudge<Repository> =
    BinaryCompositeJudge(models.map { ProductionCodeDetectorJudge(handler, executor, it) })