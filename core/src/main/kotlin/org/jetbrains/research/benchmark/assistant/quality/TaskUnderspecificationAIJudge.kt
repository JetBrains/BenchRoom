package org.jetbrains.research.benchmark.assistant.quality

import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.markdown.markdown
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.runStructuredZeroShotAgent
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.CompositeJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.JudgeResult
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels

internal class CompositeTaskUnderspecificationAIJudge(
    delegates: List<AIJudge<PatchesAndProblemStatement, TaskProblemSeverity>>
) : CompositeJudge<PatchesAndProblemStatement, TaskProblemSeverity>(delegates) {
    override val id: String = "task_underspecification_composite_judge"

    /**
     * Aggregate results by majority voting. In case of a tie, the result with the lowest severity is chosen, since
     * the judges tend to overestimate the severity of task underspecification.
     */
    override suspend fun aggregate(
        input: PatchesAndProblemStatement,
        results: List<JudgeResult<TaskProblemSeverity>>
    ): TaskProblemSeverity {
        return results.map { it.result }.majority()
    }

    private fun List<TaskProblemSeverity>.majority(): TaskProblemSeverity {
        val counts = this.groupingBy { it }.eachCount()
        val maxCount = counts.maxOf { it.value }

        return counts.filterValues { it == maxCount }
            .keys
            .minOrNull() ?: throw IllegalStateException("Empty results")
    }

}

class TaskUnderspecificationAIJudge(
    val handler: EventHandlerConfig.() -> Unit,
    val executor: PromptExecutor,
    val model: LLModel = BenchRoomModels.GPT5.llModel
): AIJudge<PatchesAndProblemStatement, TaskProblemSeverity> {
    override val id: String = "task_underspecification_judge"

    private val systemPrompt = prompt(id = "task_underspecification_judge") {
        system {
            markdown {
                h1("You are an experienced software developer.")
                h2("Your task is to assess whether a given problem statement is underspecified for the given patch.")
                +"In other words, you need to determine whether the given patch can be produced from the problem statement without any additional context."

                h2("Label the problem statement with these 4 possible labels:")
                bulleted {
                    item("NONE: The issue is well-specified and it is clear what is required for a successful solution.")
                    item("LOW: There are some blanks to fill in about the issue, but there is a sensible interpretation of what is required for a successful solution.")
                    item("MEDIUM: The issue is vague and there is room for ambiguity. It is unclear what a successful solution would look like.")
                    item("HIGH: It is almost impossible to understand what you are being asked to do without further information.")
                }

                h1("IMPORTANT: Do not be conservative in your judgement. Developers can figure a lot of things out.")
            }
        }
    }

    override suspend fun evaluate(input: PatchesAndProblemStatement): TaskProblemSeverity {
        val userPrompt = markdown {
            +"This is the problem statement:"
            horizontalRule()
            +input.problemStatement
            horizontalRule()
            +"This is the code patch:"
            horizontalRule()
            +input.codePatch
            horizontalRule()
            +"Label the problem statement as best as you can. Use the labels NONE, LOW, MEDIUM, and HIGH."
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
    private class TaskProblemSeverityResult(val severity: TaskProblemSeverity)

}