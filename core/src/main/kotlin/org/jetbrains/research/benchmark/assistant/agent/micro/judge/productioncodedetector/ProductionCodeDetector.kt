package org.jetbrains.research.benchmark.assistant.agent.micro.judge.productioncodedetector

import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.markdown.markdown
import ai.koog.prompt.params.LLMParams
import ai.koog.prompt.structure.json.JsonStructure
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.runStructuredZeroShotAgent
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.JudgeModel
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels

/**
 * The `ProductionCodeDetector` is a specialized zero-shot agent designed to analyze
 * repository metadata and determine if the repository is production code.
 *
 * @property maxRepeat The maximum number of retries allowed during production code detection.
 */
internal class ProductionCodeDetector(
    private val handler: EventHandlerConfig.() -> Unit,
    private val executor: PromptExecutor,
    private val judgeModel: JudgeModel,
    val maxRepeat: Int = 3
) {

    private val prompt = prompt(
        id = NAME,
        params = LLMParams(
            schema = ProductionCodeDetectorResult.structure.schema,
            temperature = judgeModel.temperature
        )
    ) {
        system {
            markdown {
                +"You are a project analyzer specialized in determining whether a repository is developed as a production code by given a project's title and description content."
                +"If the repository is for learning purposes or demonstration, it is a non-production code."
            }
        }
    }

    /**
     * Determines if the specified repository is identified as production code.
     *
     * @param repoOwner The owner of the repository.
     * @param repoName The name of the repository.
     * @param repoDescription An optional description of the repository. Can be null.
     * @return `true` if the repository is classified as containing production code, `false` otherwise.
     */
    suspend fun containsProductionCode(
        repoOwner: String,
        repoName: String,
        repoDescription: String?
    ): Boolean {
        val agentInput = markdown {
            +"Here is the project's owner, title and description:"
            +"Project Owner: $repoOwner"
            +"Project Title: $repoName"
            +"Project Description: $repoDescription"
            +"Is the project a production code?"
            newline()
        }
        val result = runStructuredZeroShotAgent(
            handler, executor, NAME, prompt, judgeModel.model,
            agentInput = agentInput,
            examples = listOf(
                ProductionCodeDetectorResult(containsProductionCode = true),
                ProductionCodeDetectorResult(containsProductionCode = false)
            ),
            maxRetries = maxRepeat,
            fixingModel = BenchRoomModels.GPT4_1MiniWithFallback.llModel,
        )
        return result?.containsProductionCode ?: false
    }

    companion object {
        const val NAME = "production-code-detector"
    }
}


@Serializable
data class ProductionCodeDetectorResult(
    @SerialName("contains_production_code")
    val containsProductionCode: Boolean
) {
    companion object {
        val structure = JsonStructure.create<ProductionCodeDetectorResult>(
            examples = listOf(
                ProductionCodeDetectorResult(containsProductionCode = true),
                ProductionCodeDetectorResult(containsProductionCode = false)
            )
        )
    }
}
