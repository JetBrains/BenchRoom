package org.jetbrains.research.benchmark.assistant.quality

import java.nio.file.Path
import kotlin.io.path.writeText
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.CustomEventHandler
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.tasks.extractTasksFromFile
import org.jetbrains.research.benchmark.assistant.util.models.BenchRoomModels
import org.jetbrains.research.benchmark.assistant.util.promptexecutor.createLiteLLMPromptExecutor

private val json = Json { prettyPrint = true }

fun main(args: Array<String>) = runBlocking {
    val argsMap = parseArgs(args)
    val inputPath = Path.of(requireNotNull(argsMap["--input"]) { "Missing --input argument" })
    val outputPath = Path.of(requireNotNull(argsMap["--output"]) { "Missing --output argument" })
    val judgeSelection = JudgeSelection.valueOf((argsMap["--judges"] ?: "both").uppercase())
    val concurrency = argsMap["--concurrency"]?.toInt() ?: 20
    val retries = argsMap["--retries"]?.toInt() ?: 3

    val tasks = extractTasksFromFile<SWETask>(filePath = inputPath)

    val executor = createLiteLLMPromptExecutor()
    val underspecificationJudge = TaskUnderspecificationAIJudge(
        handler = CustomEventHandler.create(),
        executor = executor,
        model = BenchRoomModels.GPT5.llModel
    )
    val overspecificationJudge = TestOverspecificationAIJudge(
        handler = CustomEventHandler.create(),
        executor = executor,
        model = BenchRoomModels.GPT5.llModel
    )

    when (judgeSelection) {
        JudgeSelection.BOTH -> {
            val underspecificationResults = runBatch(underspecificationJudge, tasks, concurrency, retries)
            val overspecificationResults = runBatch(overspecificationJudge, tasks, concurrency, retries)
            outputPath.writeText(json.encodeToString(combineSpecificationResults(underspecificationResults, overspecificationResults)))
        }
        JudgeSelection.UNDERSPECIFICATION -> {
            val results = runBatch(underspecificationJudge, tasks, concurrency, retries)
            outputPath.writeText(json.encodeToString(results))
        }
        JudgeSelection.OVERSPECIFICATION -> {
            val results = runBatch(overspecificationJudge, tasks, concurrency, retries)
            outputPath.writeText(json.encodeToString(results))
        }
    }
}

private fun parseArgs(args: Array<String>): Map<String, String> {
    val result = mutableMapOf<String, String>()
    var i = 0
    while (i < args.size) {
        if (args[i].startsWith("--") && i + 1 < args.size) {
            result[args[i]] = args[i + 1]
            i += 2
        } else {
            i++
        }
    }
    return result
}
