package org.jetbrains.research.benchmark.assistant.agent.micro

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.markdown.markdown
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.runStructuredZeroShotAgent
import org.jetbrains.research.benchmark.assistant.util.PatchParser
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels


interface TestSuitePathExtractor {
    suspend fun extractTestSuitePaths(testPatch: String): List<String>
}

class AITestSuitePathExtractor
    (
    private val handler: EventHandlerConfig.() -> Unit,
    private val executor: PromptExecutor,
    val maxRepeat: Int = 3
) : TestSuitePathExtractor {

    private val logger = LoggerFactory.create(AITestSuitePathExtractor::class)
    private val model = BenchRoomModels.GPT4_1.llModel

    private val prompt = prompt(id = NAME) {
        system {
            markdown {
                +"You are a test suite path extractor."
                +"When given a diff, you need to return the list of test suite paths that this diff modifies."
                h1("IMPORTANT:")
                +"Only return paths of files that actually contain test suites (files with test classes and test methods)."
                newline()
                +"DO NOT include:"
                +"- Test resource files (e.g., files in resources/, fixtures/, test data files)"
                +"- Test utility files (e.g., TestUtils, TestHelper, BaseTest, AbstractTest)"
                +"- Test fixture files (e.g., Fixtures, MockData, TestData)"
                +"- Configuration files (e.g., .xml, .json, .yml, .properties in test directories)"
                +"- Any file that doesn't contain actual test cases with test methods"
                newline()
                +"ONLY include files that contain actual executable test methods/functions (e.g., @Test, test_, it(), describe())."
            }
        }
    }


    override suspend fun extractTestSuitePaths(testPatch: String): List<String> {
        val result = runStructuredZeroShotAgent<TestSuitePathsResult>(
            handler = handler,
            executor = executor,
            prompt = prompt,
            model = model,
            agentName = NAME,
            agentInput = markdown {
                +"This is the patch:"
                +testPatch
                +"Return the list of test suite paths that this patch modifies."
                newline()
            },
            examples = listOf(
                TestSuitePathsResult(listOf("src/test/kotlin/SumTest.kt", "src/test/kotlin/MathTest.kt")),
                TestSuitePathsResult(listOf("src/test/java/ConfigTest.java"))
            ),
            maxRetries = maxRepeat
        )
        logger.debug { "Result: $result" }

        return result?.paths ?: HeuristicTestSuitePathExtractor.extractTestSuitePaths(testPatch)
    }

    companion object {
        const val NAME = "test-suite-path-extractor"
    }

    // If we dont wrap this in a class, the structured response API does not accept it as the desired output type.
    @Serializable
    data class TestSuitePathsResult(
        val paths: List<String>
    )
}

internal object HeuristicTestSuitePathExtractor : TestSuitePathExtractor {
    override suspend fun extractTestSuitePaths(testPatch: String): List<String> {
        return PatchParser.parseFilePatches(testPatch).map { it.newPath }
    }
}