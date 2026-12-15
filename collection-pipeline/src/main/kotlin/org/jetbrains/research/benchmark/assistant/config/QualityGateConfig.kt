package org.jetbrains.research.benchmark.assistant.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class QualityGateConfig(
    @SerialName("tests_presence")
    val testsPresence: Boolean,
    @SerialName("test_commands_present")
    val testCommandsPresent: Boolean,
    @SerialName("command_base_dynamic_test_validation")
    val commandBaseDynamicTestValidation: Boolean,
    @SerialName("ai_problem_statement_generation")
    val aiProblemStatementGeneration: ProblemStatementGateConfig,
    @SerialName("issue_tags_addition")
    val issueTagsAddition: Boolean,
    @SerialName("test_command_execution")
    val testCommandExecution: Boolean,
) {
    companion object
}
