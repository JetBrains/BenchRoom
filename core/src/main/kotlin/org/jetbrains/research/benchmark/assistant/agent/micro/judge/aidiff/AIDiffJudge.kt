package org.jetbrains.research.benchmark.assistant.agent.micro.judge.aidiff

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.markdown.markdown
import ai.koog.prompt.params.LLMParams
import ai.koog.prompt.structure.json.JsonStructure
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.runStructuredZeroShotAgent
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.AIJudge
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.JudgeModel
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels

/**
 * Asks [judgeModel] whether a code change meets the user's [criterion]. The criterion is free text, e.g. "Does the
 * change fix a bug rather than add a feature?"; the model must answer it with `yes` or `no` and its reasoning.
 */
class AIDiffJudge(
    private val handler: EventHandlerConfig.() -> Unit,
    private val executor: PromptExecutor,
    private val judgeModel: JudgeModel,
    private val criterion: String,
    private val maxRepeat: Int = 3,
) : AIJudge<CodeChange, DiffVerdict> {

    override val id: String = "ai_diff_judge"

    private val logger = LoggerFactory.create(AIDiffJudge::class)

    private val prompt = prompt(
        id = NAME,
        params = LLMParams(
            schema = AIDiffAnswer.structure.schema,
            temperature = judgeModel.temperature,
        )
    ) {
        system {
            markdown {
                +"You review code changes for a benchmark dataset collection pipeline."
                +"The user states a criterion and then shows one code change: its title, its description and its unified diff."
                +"Decide whether the code change satisfies the criterion."
                bulleted {
                    item("Judge by what the diff actually does; use the title and description as context, not as proof.")
                    item("Explain the decision briefly in `reasoning`, then give `answer`.")
                    item("`answer` is exactly `yes` when the change satisfies the criterion and exactly `no` otherwise.")
                }
            }
        }
    }

    override suspend fun evaluate(input: CodeChange): DiffVerdict {
        val answer = runStructuredZeroShotAgent(
            handler, executor, NAME, prompt, judgeModel.model,
            agentInput = markdown {
                h1("Criterion")
                +criterion
                h1("Code change")
                +"Title: ${input.title}"
                if (input.description.isNotBlank()) {
                    +"Description:"
                    +input.description
                }
                +"Diff:"
                codeblock(input.diff, "diff")
                +"Does the code change satisfy the criterion?"
            },
            examples = AIDiffAnswer.examples,
            maxRetries = maxRepeat,
            fixingModel = BenchRoomModels.GPT4_1MiniWithFallback.llModel,
        )
        logger.debug { "Result: $answer" }
        return answer?.toVerdict() ?: DiffVerdict.Undecided
    }

    companion object {
        const val NAME = "ai-diff-judge"
    }
}

@Serializable
data class AIDiffAnswer(
    val reasoning: String,
    val answer: String,
) {
    fun toVerdict(): DiffVerdict = when (answer.trim().lowercase()) {
        "yes" -> DiffVerdict.Decided(passes = true, reasoning = reasoning)
        "no" -> DiffVerdict.Decided(passes = false, reasoning = reasoning)
        else -> DiffVerdict.Undecided
    }

    companion object {
        val examples = listOf(
            AIDiffAnswer(reasoning = "The diff adds a null check that the issue asked for and a test for it.", answer = "yes"),
            AIDiffAnswer(reasoning = "The diff only bumps dependency versions, which the criterion excludes.", answer = "no"),
        )
        val structure = JsonStructure.create<AIDiffAnswer>(examples = examples)
    }
}
