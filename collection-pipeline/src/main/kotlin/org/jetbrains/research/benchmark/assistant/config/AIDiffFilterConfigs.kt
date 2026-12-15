package org.jetbrains.research.benchmark.assistant.config

import ai.koog.prompt.executor.model.PromptExecutor
import org.jetbrains.research.benchmark.assistant.CustomEventHandler
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.JudgeModel
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff.AIDiffJudge
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.AIDiffFilterConfig
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels

fun AIDiffFilterConfig.judge(executor: PromptExecutor): AIDiffJudge {
    val entry = BenchRoomModels.require(model)
    return AIDiffJudge(
        handler = CustomEventHandler.create(),
        executor = executor,
        judgeModel = JudgeModel(entry.llModel),
        criterion = prompt,
    )
}
