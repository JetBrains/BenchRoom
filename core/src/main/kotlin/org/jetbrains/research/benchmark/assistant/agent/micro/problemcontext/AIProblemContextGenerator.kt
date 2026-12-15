package org.jetbrains.research.benchmark.assistant.agent.micro.problemcontext

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import ai.koog.agents.features.eventHandler.feature.EventHandlerConfig
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.markdown.markdown
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.runStructuredZeroShotAgent
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FileChangeMode
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.util.PatchParser
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels
import org.jetbrains.research.benchmark.assistant.vcs.commit.Commit
import org.jetbrains.research.benchmark.assistant.vcs.common.Comment
import org.jetbrains.research.benchmark.assistant.vcs.issue.Issue
import org.jetbrains.research.benchmark.assistant.vcs.pr.PullRequestExtended
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService

class AIProblemContextGenerator(
    private val handler: EventHandlerConfig.() -> Unit,
    private val executor: PromptExecutor,
    private val codePatch: String,
    private val testPatch: String,
    private val repoService: RepoService,
    private val model: LLModel = fromModel(LLMProvider.Anthropic),
    private val classicalProblemContextGenerator: ClassicalProblemContextGenerator = ClassicalProblemContextGenerator(),
    val maxRepeat: Int = 3
) : ProblemContextGenerator {

    private val logger = LoggerFactory.create(AIProblemContextGenerator::class)
    private val prompt = prompt(id = NAME) {
        system {
            markdown {
                +"You will be given a pull request that contains changes to a project's code."
                +"Your task is to generate an issue description as if it was written by a developer."

                h2("You will be provided with:")
                numbered {
                    item("**Modified files for context**: The content of modified files before the change, for context.")
                    item("**Main patch**: The primary code changes being made")
                    item("**Test patch**: The test changes that validate the main patch")
                }

                h2("Think about the task and consider the following questions:")
                bulleted {
                    item("Do the changes represent a bug fix, a new feature, refactoring, documentation, etc.?")
                    item("How would such changes be described or requested in a GitHub issue?")
                    item("What information would a person describing the issue provide?")
                    item("What level of detail is sufficient to solve the problem satisfying the test patch?")
                }

                +"Once you have considered the above questions, generate the task description."

                h2("Follow these guidelines:")
                numbered {
                    item("**Right balance of detail**: The generated description should be sufficient to solve the problem but shouldn't leak the exact solution. Avoid including the analysis of why the problem occurs or how it was fixed.")
                    item("**Prefer realism**: When deciding on the amount of detail, consider what a skilled developer would include. They might try to provide some reproducibility steps or pseudocode to help explain the issue. But they are unlikely to include every possible detail.")
                    item("**Prefer behavior to implementation**: Try to understand the problem being solved and describe it in terms of behavior, from the perspective of the user (who could be a developer or a non-developer, depending on the repository and the exact task).")
                    item("**Do not leak test details**: Avoid including overly specific test cases in the description.")
                    item("**Avoid corporate/product language**: Skip phrases like \"enhance user experience\" or \"ensure consistency\" - be direct about the technical issue, the way an experienced developer would describe it.")
                    item("**Add appropriate context**: Developers often include broken code snippets, partial solutions, reference user complaints, etc. Understand the type of change being made and consider whether it would be helpful to generate additional context.")
                }
            }
        }
    }

    override suspend fun generateProblemContext(
        prExtended: PullRequestExtended,
        prComments: List<Comment>,
        resolvedIssues: List<Issue>
    ): SWETask.ProblemContext = coroutineScope {
        val classicalProblemContext =
            classicalProblemContextGenerator.generateProblemContext(prExtended, prComments, resolvedIssues)
        generateFromClassicalProblemContext(
            classicalProblemContext,
            prExtended.owner,
            prExtended.repo,
            prExtended.baseCommit
        )
    }

    override suspend fun generateProblemContext(
        commit: Commit,
        resolvedIssues: List<Issue>
    ): SWETask.ProblemContext = coroutineScope {
        val classicalProblemContext = classicalProblemContextGenerator.generateProblemContext(commit, resolvedIssues)
        generateFromClassicalProblemContext(
            classicalProblemContext,
            commit.repoOwner,
            commit.repoName,
            commit.parentHashes.first()
        )
    }

    suspend fun generateFromClassicalProblemContext(
        classicalProblemContext: SWETask.ProblemContext,
        owner: String,
        repoName: String,
        baseCommitSha: String,
    ): SWETask.ProblemContext = coroutineScope {
        val modifiedCodeFilesContext = buildModifiedFilesContext(codePatch, repoService, owner, repoName, baseCommitSha)
        val modifiedTestFilesContext = buildModifiedFilesContext(testPatch, repoService, owner, repoName, baseCommitSha)

        val agentInput = markdown {
            h2("Code Change context:")
            +"The following information are provided in the code change (PR or commits):"
            br()

            if (classicalProblemContext.problemStatement.isNotBlank()) {
                h3("Problem Statement (created by merging issues' title and body):")
                +classicalProblemContext.problemStatement
            }

            classicalProblemContext.hintsText?.let {
                h3("Hints (created by merging comments before the first commit date):")
                +it
            }

            h2("Modified code files:")
            +modifiedCodeFilesContext

            h2("Modified test files:")
            +modifiedTestFilesContext
        }

        val result = runStructuredZeroShotAgent<ProblemHint>(
            handler = handler,
            executor = executor,
            agentName = NAME,
            prompt = prompt,
            model = model,
            agentInput = agentInput,
            examples = ProblemHint.examples,
            maxRetries = maxRepeat,
        )

        if (result != null) {
            logger.debug { "problem statement (after AI): ${result.problemStatement}" }
            SWETask.ProblemContext(
                problemStatement = result.problemStatement,
                hintsText = classicalProblemContext.hintsText,
                tags = (classicalProblemContext.tags ?: emptySet()) + "problem-statement-generated-by-${model.id}"
            )
        } else {
            throw IllegalStateException("AI did not provide any results.")
        }
    }

    companion object {
        const val NAME = "problem-context-generator"

        fun fromModel(model: LLMProvider): LLModel = when (model) {
            LLMProvider.Anthropic -> BenchRoomModels.Opus4_5.llModel
            LLMProvider.OpenAI -> BenchRoomModels.GPT5_4.llModel
            else -> throw IllegalArgumentException("Unsupported model: $model. This process only supports Anthropic and OpenAI models.")
        }
    }
}


@Serializable
data class ProblemHint(
    @SerialName("problem_statement")
    val problemStatement: String
) {
    companion object {
        val examples = listOf(
            ProblemHint(
                problemStatement = markdown {
                    +"Prevent inefficient internal conversion from `BigDecimal` to `BigInteger` wrt ultra-large scale"
                    br()
                    +"(note: somewhat related to #967)"
                    br()
                    +"Although we have reasonable protections against direct parsing/decoding of both `BigDecimal` (as of 2.15 release candidates), regarding \"too long\" numbers (by textual representation), it appears there may be one performance problem that only occurs if:"
                    numbered {
                        item("incoming number is large JSON floating-point number, using scientific notation (i.e. not long textually)")
                        item("due to target type being `BigInteger`, there is coercion (BigDecimal.toBigInteger())")
                    }
                    +"If so, performance can deteriorate significantly."
                    br()
                    +"If this turns out to be true, we may need to limit magnitude (scale) of floating-point numbers that are legal to convert; this could be configurable limit (either new value in `StreamReadConstraints`, or derivative of max number length?) or, possibly just hard-coded value."
                }
            ),

            ProblemHint(
                problemStatement = markdown {
                    +"Offer a way to directly set `StreamReadConstraints` via `JsonFactory` (not just Builder)"
                    br()
                    +"Although Builder-style configuration is becoming preferred for Jackson in 2.x (and the only way in 3.0), there is need to support mutable configuration for some key configuration. While for any truly new, optional functionality Builder-style may be sufficient, processing limits change existing behavior so they must be available via \"legacy\" style configuration too. This is in particular important for frameworks that do not fully control configurability but expose it to their users; and expecting users to change interfaces/mechanisms for `ObjectMapper`/`JsonFactory` configuration is a big ask (not to mention compatibility nightmare)."
                    br()
                    +"So, before 2.15.0 final, let's ensure `StreamReadConstraints` can be set on `JsonFactory`: it can not (alas!) be immutable until 3.0."
                }
            )
        )
    }
}

// ── Private helpers ────────────────────────────────────────────────────────────

internal suspend fun buildModifiedFilesContext(
    patch: String,
    repoService: RepoService,
    owner: String,
    repoName: String,
    baseCommitSha: String,
): String = PatchParser.parseFilePatches(patch)
    .map { filePatch -> buildFilePatchSection(filePatch, repoService, owner, repoName, baseCommitSha) }
    .joinToString("\n\n")

internal suspend fun buildFilePatchSection(
    patch: FilePatch,
    repoService: RepoService,
    owner: String,
    repoName: String,
    baseCommitSha: String,
): String = when (patch.mode) {
    FileChangeMode.ADDED -> markdown {
        h3(patch.newPath)
        +"This file was added."
        br()
        code(patch.diff)
    }

    FileChangeMode.DELETED -> markdown {
        h3("${patch.oldPath} → ${patch.newPath}")
        +"This file was deleted."
        br()
        code(patch.diff)
    }

    FileChangeMode.MODIFIED -> {
        val fileContent = repoService.getFileContentAtCommit(owner, repoName, baseCommitSha, patch.oldPath)
        markdown {
            h3(patch.newPath)
            +"This file is modified."
            if (fileContent != null && fileContent != "Bad Request") {
                val clipped = clipFileContent(fileContent, extractOldLineRanges(patch.diff))
                +"Relevant content before the change:"
                code(clipped)
            }
            +"Applied diff:"
            code(patch.diff)
        }
    }

    FileChangeMode.RENAMED -> markdown {

        h3("${patch.oldPath} → ${patch.newPath}")
        +"This file was renamed."
        br()
        code(patch.diff)
    }
}

internal fun extractOldLineRanges(diff: String): List<IntRange> {
    val hunkHeader = Regex("""@@ -(\d+)(?:,(\d+))? \+\d+(?:,\d+)? @@""")
    return hunkHeader.findAll(diff).map { match ->
        val start = match.groupValues[1].toInt()
        val count = match.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: 1
        start until (start + count)
    }.toList()
}

internal fun clipFileContent(content: String, lineRanges: List<IntRange>, contextLines: Int = 3): String {
    if (lineRanges.isEmpty()) return content
    val lines = content.lines()
    val totalLines = lines.size

    val expanded = lineRanges.map { range ->
        maxOf(1, range.first - contextLines)..minOf(totalLines, range.last + contextLines)
    }.filter { it.first <= it.last }
        .sortedBy { it.first }

    // All ranges are beyond the file's actual line count — return full content as fallback
    if (expanded.isEmpty()) return content

    val merged = mutableListOf<IntRange>()
    for (range in expanded) {
        if (merged.isEmpty() || range.first > merged.last().last + 1) {
            merged.add(range)
        } else {
            val last = merged.removeLast()
            merged.add(last.first..maxOf(last.last, range.last))
        }
    }

    return merged.joinToString("\n...\n") { range ->
        lines.subList(range.first - 1, minOf(range.last, totalLines)).joinToString("\n")
    }
}
