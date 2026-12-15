package org.jetbrains.research.benchmark.assistant.tools.subgraph

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.typeToken
import kotlinx.serialization.Serializable

internal object EnvironmentSetupFinishTool :
    Tool<EnvironmentSetupFinishTool.Result, EnvironmentSetupFinishTool.Result>(
        argsType = typeToken<Result>(),
        resultType = typeToken<Result>(),
        name = EnvironmentSetupFinishTool.NAME,
        description = """
            Call this tool when you have finished setting up the project environment and running all required test suites.
            Provide both setup commands (one-time environment initialization) and build commands (repeatable compilation/build steps), and the name and command for each test suite that was executed.
            In case of failure in setting up the environment or running tests, provide an explanation of the issues encountered and any corrective actions taken.
        """.trimIndent()
    ) {

    @Serializable
    data class TestResult(
        @property:LLMDescription("The name of the test suite following the format '<module>:<package>.<TestSuiteName>' or '<package>.<TestSuiteName>' if no module exists")
        val testSuiteName: String,
        @property:LLMDescription("The command to execute the test suite, as simple as possible. Prefer starting with just the test execution framework (e.g., 'pytest tests/foo/', './gradlew test --tests FooTest', 'mvn test -Dtest=FooTest')")
        val testCommand: String,
    )

    @Serializable
    data class Result(
        @property:LLMDescription("true if the project could not be set up or the required test suites could not be run")
        val isRejected: Boolean,
        @property:LLMDescription("Map from module name to the list of commands used to set up that module (e.g., installing dependencies, configuring environment). Use empty string \"\" for root-level or cross-module commands. These commands are run once during initial setup.")
        val setupCommands: Map<String, List<String>>,
        @property:LLMDescription("Map from module name to the list of commands used to build that module (e.g., compile, build). Use empty string \"\" for root-level or cross-module commands. These commands should be repeatable and will be run again after applying patches.")
        val buildCommands: Map<String, List<String>> = emptyMap(),
        @property:LLMDescription("The execution result for each test suite that was run")
        val testResults: List<TestResult> = emptyList(),
        @property:LLMDescription("In 1 to 3 sentences, explain the overall success or failure of the environment setup and test execution process, highlighting any significant issues or unexpected outcomes. IMPORTANT: If the tests cannot made green, give reasons that PROVE that this is the case")
        val explanation: String = ""
    ) {
        // Both maps use "" for root-level commands, so `setupCommands + buildCommands` would let the build
        // commands replace the setup commands of the same module.
        fun initCommands(): Map<String, List<String>> =
            (setupCommands.keys + buildCommands.keys).associateWith {
                setupCommands[it].orEmpty() + buildCommands[it].orEmpty()
            }
    }

    const val NAME = "__environment_setup_finish__"

    override suspend fun execute(args: Result): Result = args
}
