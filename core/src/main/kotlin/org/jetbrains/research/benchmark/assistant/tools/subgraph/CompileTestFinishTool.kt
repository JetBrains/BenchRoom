package org.jetbrains.research.benchmark.assistant.tools.subgraph

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.typeToken
import kotlinx.serialization.Serializable

internal object CompileTestFinishTool :
    Tool<CompileTestFinishTool.Result, CompileTestFinishTool.Result>(
        name = CompileTestFinishTool.NAME,
        argsType = typeToken<Result>(),
        resultType = typeToken<Result>(),
        description = """
            Call this tool when you have finished compiling all required test files.
            Provide the exact compile command used for each test file. If multiple test files belong to the same module, they will share the same compile command.
        """.trimIndent()
    ) {

    const val NAME = "__compile_test_finish__"

    @Serializable
    data class TestResult(
        @property:LLMDescription("The name of the test suite following the format '<module>:<package>.<TestSuiteName>' or '<package>.<TestSuiteName>' if no module exists")
        val testSuiteName: String,
        @property:LLMDescription("The command used to compile that test file. Tests in the same module will share the same compile command (e.g. './gradlew :core:testClasses'")
        val compilationCommand: String,
    )

    @Serializable
    data class Result(
        @property:LLMDescription("Compilation command for each test file.")
        val compileCommands: List<TestResult>,
    )

    override suspend fun execute(args: Result): Result = args
}