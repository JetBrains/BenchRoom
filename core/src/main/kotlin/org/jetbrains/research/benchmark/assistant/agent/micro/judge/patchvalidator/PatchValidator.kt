package org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchvalidator

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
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

internal class PatchValidator(
    private val handler: EventHandlerConfig.() -> Unit,
    private val executor: PromptExecutor,
    private val judgeModel: JudgeModel,
    val maxRepeat: Int = 3
) {

    private val logger = LoggerFactory.create(PatchValidator::class)


    private val prompt = prompt(
        id = NAME,
        params = LLMParams(
            schema = PatchValidationResult.structure.schema,
            temperature = judgeModel.temperature
        )
    ) {
        system {
            markdown {
                +"you are an expert code reviewer"
                +"The user will provide a full patch including all diffs introduced by it."
                +"You need to validate that patch based on following strategy and criteria:"
                h1("Patch validation Strategy")
                bulleted {
                    item("Split changes to two part: test-patch, which includes all changes to test files; and code-path: all other changes to non-test files")
                    item("Check if the code-patch has introduced/updated/deleted any API function or variable, etc that can be potentially used in the test. For example, if the patch adds a new method m1().")
                    item("Check if the test-patch has any usage of the previously detected API variable, etc. For example, if the patch adds (or modify) new test case that uses method m1().")
                    item("Based on this separation validate the patch with following criteria")
                }
                h1("Patch validation Criteria")
                bulleted {
                    item("If the tests test the changed API, then patch is invalid. For example, the patch adds a new test case that use method m1(), and at the same time the patch also adds a new method m1(). Then the patch is invalid.")
                    item("In other cases the patch is valid")
                }
            }
        }
    }

    suspend fun validatePatch(patch: String): Boolean {
        val result = runStructuredZeroShotAgent(
            handler, executor, NAME, prompt, judgeModel.model,
            agentInput = markdown {
                +"Here is the patch:"
                horizontalRule()
                +patch
                horizontalRule()
                +"Is the patch valid?"
            },
            examples = listOf(
                PatchValidationResult(isValid = true),
                PatchValidationResult(isValid = false)
            ),
            maxRetries = maxRepeat,
            fixingModel = BenchRoomModels.GPT4_1MiniWithFallback.llModel,
        )
        logger.debug { "Result: $result" }
        return result?.isValid ?: false
    }

    companion object {
        const val NAME = "patch-validator"
    }
}


@Serializable
data class PatchValidationResult(
    @SerialName("is_valid")
    val isValid: Boolean
) {
    companion object {
        val structure = JsonStructure.create<PatchValidationResult>(
            examples = listOf(
                PatchValidationResult(isValid = true),
                PatchValidationResult(isValid = false)
            )
        )
    }
}