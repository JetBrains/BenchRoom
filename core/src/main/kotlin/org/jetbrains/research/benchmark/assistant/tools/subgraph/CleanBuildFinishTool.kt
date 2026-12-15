package org.jetbrains.research.benchmark.assistant.tools.subgraph

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.typeToken
import kotlinx.serialization.Serializable

internal object CleanBuildFinishTool :
    Tool<CleanBuildFinishTool.Result, CleanBuildFinishTool.Result>(
        argsType = typeToken<Result>(),
        resultType = typeToken<Result>(),
        description = """
        Call this tool when you have finished performing a clean build of the project.
        Provide the clean commands used to remove build artifacts and then rebuild the project.
    """.trimIndent(),
        name = CleanBuildFinishTool.NAME,
    ) {

    @Serializable
    data class Result(
        @property:LLMDescription("true if the clean build failed")
        val isRejected: Boolean,
        @property:LLMDescription("Map from module name to the list of clean commands used for that module (e.g., './gradlew clean', 'mvn clean'). Use empty string \"\" for root-level or cross-module commands.")
        val cleanCommands: Map<String, List<String>> = emptyMap(),
    )

    const val NAME = "__clean_build_finish__"

    override suspend fun execute(args: Result): Result = args
}
