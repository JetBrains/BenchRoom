package org.jetbrains.research.benchmark.assistant.quality

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.markdown.markdown
import java.io.EOFException
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.runStructuredZeroShotAgent
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.util.PatchParser
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels

class TestOverspecificationAIJudge(
    val handler: EventHandlerConfig.() -> Unit,
    val executor: PromptExecutor,
    val model: LLModel = BenchRoomModels.GPT5.llModel
): AIJudge<PatchesAndProblemStatement, TaskProblemSeverity> {
    override val id: String = "test_overspecification_judge"

    private val logger = LoggerFactory.create(TestOverspecificationAIJudge::class)

    private val systemPrompt = prompt(id = "test_overspecification_judge") {
        system {
            markdown {
                h1("you are an AI engineer, you are collecting an SWE-like dataset of projects, and you want to filter out tasks with overly specific tests.")
                h2("Your task is to assess whether the given tests are overspecified for the given problem statement")
                +"The unit tests used to evaluate the correctness of a solution are often overly specific, and in some cases are even unrelated to the problem statement."
                +"This potentially causes correct solutions to be rejected."

                h2("Label the tests with these 4 possible severity labels:")
                bulleted {
                    item("NONE: The tests perfectly cover all possible solutions.")
                    item("LOW: The tests cover the majority of correct solutions, however some unusual solutions may be missed.")
                    item("MEDIUM: The tests work but some perfectly reasonable solutions may be missed by the tests.")
                    item("HIGH: The tests are too narrow/broad or they look for something different than what the problem statement is about.")
                }

                +"Always mention the most severe overly specific tests as the `problems` attribute, and only then give the label based on that."
                +"IMPORTANT: Provide a very good reasoning before giving a label. ONLY mark something of MEDIUM or HIGH if the tests are too specific."
                +"You are only given parts of the test patch. It is okay if they dont assert all possible behavior."
            }
        }
    }

    override suspend fun evaluate(input: PatchesAndProblemStatement): TaskProblemSeverity {
        val patches = PatchParser.parseFilePatches(input.testPatch)
        return patches.maxOfOrNull { classifySingleFilePatchWithRetry(input.problemStatement, it.diff) }!!
    }

    private suspend fun classifySingleFilePatchWithRetry(
        problemStatement: String,
        singleFileTestPatch: String,
        maxRetries: Int = 3,
    ): TaskProblemSeverity {
        var retries = 0
        while (retries < maxRetries) {
            try {
                return classifySingleFilePatch(problemStatement, singleFileTestPatch)
            } catch (e: EOFException) {
                retries += 1
                logger.debug { "Failed to classify patch: ${e.message}" }
                logger.debug { "Retrying $retries/$maxRetries" }
            }
        }
        throw IllegalStateException("Failed to classify patch after $maxRetries retries")
    }

    private suspend fun classifySingleFilePatch(problemStatement: String, singleFileTestPatch: String): TaskProblemSeverity {
        val userPrompt = markdown {
            +"This is the problem statement:"
            horizontalRule()
            +problemStatement
            horizontalRule()
            +"This is the (partial) test patch:"
            horizontalRule()
            +singleFileTestPatch
            horizontalRule()
            +"Label the tests as best as you can. Use one of the labels in ${TaskProblemSeverity.entries.joinToString(", ")}"
        }
        val result = runStructuredZeroShotAgent<TaskProblemSeverityResult>(
            handler = handler,
            executor = executor,
            agentName = id,
            prompt = systemPrompt,
            agentInput = userPrompt,
            model = model,
        ) ?: throw IllegalStateException("Agent execution failed")

        return result.severity
    }

    @Serializable
    private class TaskProblemSeverityResult(
        val problems: String,
        val severity: TaskProblemSeverity
    )

}