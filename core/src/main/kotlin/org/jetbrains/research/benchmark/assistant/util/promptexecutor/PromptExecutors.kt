package org.jetbrains.research.benchmark.assistant.util.promptexecutor

fun createLiteLLMPromptExecutor(): CostTrackingPromptExecutor =
    CostTrackingPromptExecutor(LiteLLMPromptExecutor.create())
