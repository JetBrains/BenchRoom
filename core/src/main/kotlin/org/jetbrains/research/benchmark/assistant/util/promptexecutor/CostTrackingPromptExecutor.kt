package org.jetbrains.research.benchmark.assistant.util.promptexecutor

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.structure.json.generator.BasicJsonSchemaGenerator
import ai.koog.prompt.structure.json.generator.StandardJsonSchemaGenerator
import ai.koog.prompt.streaming.StreamFrame
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onCompletion

class CostTrackingPromptExecutor(
    private val delegate: CostReportingPromptExecutor,
) : CostReportingPromptExecutor() {

    private val logger = LoggerFactory.create(CostTrackingPromptExecutor::class)

    override suspend fun cost(): CostSnapshot = delegate.cost()

    override suspend fun execute(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): List<Message.Response> {
        return delegate.execute(prompt, model, tools).also {
            logSpentCost()
        }
    }

    override fun executeStreaming(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): Flow<StreamFrame> {
        return delegate.executeStreaming(prompt, model, tools).onCompletion {
            logSpentCost()
        }
    }

    override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
        delegate.moderate(prompt, model)

    override fun getStandardJsonSchemaGenerator(model: LLModel): StandardJsonSchemaGenerator =
        delegate.getStandardJsonSchemaGenerator(model)

    override fun getBasicJsonSchemaGenerator(model: LLModel): BasicJsonSchemaGenerator =
        delegate.getBasicJsonSchemaGenerator(model)

    override fun close() = delegate.close()

    private suspend fun logSpentCost() {
        val cost = delegate.cost()
        logger.debug { "Cost spent so far: $cost" }
    }
}
