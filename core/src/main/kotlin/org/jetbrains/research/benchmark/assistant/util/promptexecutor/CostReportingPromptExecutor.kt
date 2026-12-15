package org.jetbrains.research.benchmark.assistant.util.promptexecutor

import ai.koog.prompt.executor.model.PromptExecutor

abstract class CostReportingPromptExecutor : PromptExecutor(), CostReporting
