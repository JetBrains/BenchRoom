package org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.markdown.markdown
import ai.koog.prompt.params.LLMParams
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.runStructuredZeroShotAgent
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.JudgeModel
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels

/**
 * A classifier that uses an AI judge model to determine whether a [FilePatch] is a test file or not.
 */
internal class IsTestPatchClassifier(
    private val handler: EventHandlerConfig.() -> Unit,
    private val executor: PromptExecutor,
    private val judgeModel: JudgeModel,
    val maxRepeat: Int = 3
) {
    private val logger = LoggerFactory.create(IsTestPatchClassifier::class)
    private val prompt = prompt(id = NAME, params = LLMParams(temperature = judgeModel.temperature)) {
        system {
            markdown {
                +"you are a diff classifier agent."
                +"Given a file path and its unified diff, decide whether this patch modifies test logic or test-related resources."
                +"A patch should be classified as test if:"
                bulleted {
                    item("It modifies or adds a test file (e.g. `*Test.java`, `src/test/`, `__tests__`, etc.)")
                    item("It updates resources used specifically for testing (e.g. mock data, test JSON files, config files under `test/resources/`)")
                    item("if the changes are related to test files, then it should be classified as test. For example a patch only changing junit or mockito versions should be classified as test.")
                }
                +"Decide by the role of the file, not by its topic:"
                bulleted {
                    item("Production source that implements something about tests is code, not test: e.g. a test runner or a test framework integration under a production source root such as `src/main/`.")
                    item("A name that starts with or contains `Test` does not make a file a test; a test is a file that is itself run as a test or only read by tests.")
                    item("Most commits change at least one production file: the change the tests check.")
                }
            }
        }
    }

    // Asked only when every file of a code change was classified as test, for the files whose path looks like code
    private val reevaluationPrompt = prompt(id = REEVALUATION_NAME, params = LLMParams(temperature = judgeModel.temperature)) {
        system {
            markdown {
                +"you are a diff classifier agent reviewing an earlier decision."
                +"Every file of a code change was classified as test, so the change would have no production code: the tests would already pass without the fix and the change could not be used."
                +"Given one of its files, its unified diff and the paths of the other files, decide again whether this file is a test."
                bulleted {
                    item("It is a test only if it is itself a test, a test utility, or a resource only tests read, typically under a test source root (e.g. `test/`, `tests/`, `src/test/`).")
                    item("It is code if it is production source or a production resource, also when its name or its subject mentions tests (e.g. `TestRunner.kt` under `src/main/`).")
                }
                +"Answer test only if you are sure."
            }
        }
    }

    /**
     * Determines whether a given [FilePatch] is a test file or not.
     *
     * @return true if the patch is a test file; false otherwise.
     */
    suspend fun isTest(patch: FilePatch): Boolean {
        val result = runStructuredZeroShotAgent<DiffClassificationResult>(
            handler = handler,
            executor = executor,
            prompt = prompt,
            model = judgeModel.model,
            agentName = NAME,
            agentInput = markdown {
                +"Given the file path `${patch.newPath}` and its unified diff:"
                +patch.diff
                +"Is this patch a test?"
                newline()
            },
            examples = DiffClassificationResult.examples,
            maxRetries = maxRepeat,
            fixingModel = BenchRoomModels.GPT4_1MiniWithFallback.llModel,
        )
        logger.debug { "Result: $result" }

        return result?.isTest ?: run {
            logger.warning { "IsTest check for ${patch.newPath} via zero shot agent failed. Result is null" }
            isTestHeuristic(patch.newPath)
        }
    }

    /**
     * Decides again for [patch] after every file of its code change, [otherPaths] being the others, was classified as
     * test. Without an answer it goes by the path ([isTestHeuristic]).
     */
    suspend fun isTestOnReevaluation(patch: FilePatch, otherPaths: List<String>): Boolean {
        val result = runStructuredZeroShotAgent<DiffClassificationResult>(
            handler = handler,
            executor = executor,
            prompt = reevaluationPrompt,
            model = judgeModel.model,
            agentName = REEVALUATION_NAME,
            agentInput = markdown {
                +"The other files of the code change: ${otherPaths.joinToString { "`$it`" }.ifEmpty { "none" }}."
                +"Given the file path `${patch.newPath}` and its unified diff:"
                +patch.diff
                +"Is this patch a test?"
                newline()
            },
            examples = DiffClassificationResult.examples,
            maxRetries = maxRepeat,
            fixingModel = BenchRoomModels.GPT4_1MiniWithFallback.llModel,
        )
        logger.debug { "Reevaluation result: $result" }

        return result?.isTest ?: run {
            logger.warning { "Reevaluation of ${patch.newPath} via zero shot agent failed. Result is null" }
            isTestHeuristic(patch.newPath)
        }
    }

    companion object {
        const val NAME = "patch-classifier"
        const val REEVALUATION_NAME = "patch-classifier-reevaluation"
    }
}

