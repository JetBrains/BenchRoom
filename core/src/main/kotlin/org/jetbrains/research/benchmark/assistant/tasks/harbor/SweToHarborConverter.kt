/*
 * SweToHarborConverter — converts a SWE-format JSON dataset into Harbor task directories.
 *
 * Usage:
 *   --input  <path>    Path to the SWE-format JSON dataset file
 *   --output <path>    Output directory where Harbor task directories will be written
 *   --fallback-image-url-format <template>
 *                      Optional. Template used to construct the Docker image URL when the task
 *                      does not already have one. Supported placeholders:
 *                        {instance_id}  e.g. owner_repo-123
 *                        {repo}         e.g. owner/repo
 *                        {base_commit}  e.g. abc1234
 *                        {version}      e.g. 1.0.0
 *                      Example: registry.example.com/harbor/{instance_id}:latest
 *
 * Tasks that lack both an `environment` block and a `setup_scripts` block are skipped with a
 * warning. A warning is also emitted for tasks that end up with no image URL.
 */
package org.jetbrains.research.benchmark.assistant.tasks.harbor

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.tasks.extractTasksFromJsonString
import org.jetbrains.research.benchmark.assistant.common.model.domain.serialization.SWETaskJSONSerializer
import org.jetbrains.research.benchmark.assistant.common.model.domain.serialization.SWETaskJSONSerializer.UNKNOWN_VERSION
import java.nio.file.Path

fun main(args: Array<String>) = runBlocking {
    val config = ConverterConfig.parse(args)
    val json = withContext(Dispatchers.IO) { config.inputPath.toFile().readText() }
    println("Converting tasks from ${config.inputPath}...")
    SweToHarborConverter(config.fallbackImageUrlFormat).convert(json, config.outputPath)
    println("Done. Output: ${config.outputPath}")
}

class SweToHarborConverter(private val fallbackImageUrlFormat: String?) {

    private val logger = LoggerFactory.create(requireNotNull(this::class.qualifiedName))

    suspend fun convert(sweTaskJson: String, outputPath: Path) {
        val tasks = extractTasksFromJsonString<SWETask>(sweTaskJson, SWETaskJSONSerializer)
        for (task in tasks) {
            val prepared = prepareTask(task) ?: continue
            HarborTaskWriter.write(prepared, outputPath)
        }
    }

    private fun prepareTask(task: SWETask): SWETask? {
        val environment = resolveEnvironment(task) ?: return null
        val imageUrl = resolveImageUrl(environment, task)
        val updatedEnvironment = environment.copy(imageUrl = imageUrl)
        val updatedRepository = task.repository.copy(environment = updatedEnvironment)
        return SWETask(
            instanceId = task.instanceId,
            problemContext = task.problemContext,
            repository = updatedRepository,
            codeChange = task.codeChange,
            tests = task.tests,
            unknownEntries = task.unknownEntries,
        )
    }

    private fun resolveEnvironment(task: SWETask): Environment? {
        val environment = task.repository.environment
            ?: extractEnvironmentFromSetupScripts(task.unknownEntries)
        if (environment == null) {
            logger.warning { "Skipping ${task.instanceId} — no environment or setup_scripts found" }
        }
        return environment
    }

    private fun resolveImageUrl(environment: Environment, task: SWETask): String? {
        val imageUrl = environment.imageUrl ?: fallbackImageUrlFormat?.let { applyImageUrlTemplate(it, task) }
        if (imageUrl == null) {
            logger.warning { "${task.instanceId} has no image URL and no --fallback-image-url-format was given" }
        }
        return imageUrl
    }

    private fun extractEnvironmentFromSetupScripts(unknownEntries: Map<String, JsonElement>): Environment? {
        val setupScripts = unknownEntries["setup_scripts"]?.jsonObject ?: return null
        val dockerFileContent = setupScripts["dockerFileContent"]?.jsonPrimitive?.content ?: return null
        return Environment(dockerFileContent = dockerFileContent)
    }

    private fun applyImageUrlTemplate(format: String, task: SWETask): String =
        format
            .replace("{instance_id}", task.instanceId)
            .replace("{repo}", task.repository.fullName)
            .replace("{base_commit}", task.repository.commit)
            .replace("{version}", task.repository.version ?: UNKNOWN_VERSION)
            .lowercase()
}

internal data class ConverterConfig(
    val inputPath: Path,
    val outputPath: Path,
    val fallbackImageUrlFormat: String?,
) {
    companion object {
        fun parse(args: Array<String>): ConverterConfig {
            val map = parseArgs(args)
            return ConverterConfig(
                inputPath = Path.of(requireNotNull(map["--input"]) { "Missing --input argument" }),
                outputPath = Path.of(requireNotNull(map["--output"]) { "Missing --output argument" }),
                fallbackImageUrlFormat = map["--fallback-image-url-format"],
            )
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
    }
}
