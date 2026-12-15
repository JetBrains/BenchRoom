package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.ProjectSetupCommands
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ValidationStrategy

/**
 * On-disk fallback used when the pipeline runs without an orchestrator.
 *
 * Layout under [memoryDirectory]:
 * - `status/{taskInstanceId}/{validationStrategy}.json` — the latest accepted outcome, serialized as
 *   [ExecutionValidationMemoryStatus.Accepted]. A later acceptance replaces it. A rejection is never
 *   written, and one an earlier run left behind is read as nothing.
 * - `setup-commands/{owner}_{repo}.json` — the serialized [ProjectSetupCommands] for a repo; the
 *   latest write replaces any previous one.
 */
class FileSystemExecutionValidationMemoryStorage(
    private val memoryDirectory: Path,
) : ExecutionValidationMemoryStorage {

    private val json = Json { prettyPrint = true }
    private val statusDirectory = memoryDirectory.resolve("status")
    private val setupCommandsDirectory = memoryDirectory.resolve("setup-commands")

    override suspend fun getStatus(taskInstanceId: String, validationStrategy: ValidationStrategy): ExecutionValidationMemoryStatus? =
        readJson(
            statusDirectory.resolve(taskInstanceId).resolve("${validationStrategy.name}.json"),
            ExecutionValidationMemoryStatus.serializer(),
        )?.takeIf { it is ExecutionValidationMemoryStatus.Accepted }

    override suspend fun saveStatus(status: ExecutionValidationMemoryStatus) {
        if (status !is ExecutionValidationMemoryStatus.Accepted) return
        writeJson(
            statusDirectory.resolve(status.taskInstanceId),
            "${status.validationStrategy.name}.json",
            ExecutionValidationMemoryStatus.serializer(),
            status,
        )
    }

    override suspend fun getProjectSetupCommands(owner: String, repo: String): Map<String, List<String>>? =
        readJson(setupCommandsDirectory.resolve("${owner}_${repo}.json"), ProjectSetupCommands.serializer())?.commands

    override suspend fun saveProjectSetupCommands(commands: ProjectSetupCommands) {
        writeJson(setupCommandsDirectory, "${commands.owner}_${commands.repo}.json", ProjectSetupCommands.serializer(), commands)
    }

    private fun <T> readJson(filePath: Path, serializer: KSerializer<T>): T? {
        if (!filePath.exists()) return null
        return json.decodeFromString(serializer, filePath.readText())
    }

    private suspend fun <T> writeJson(directory: Path, fileName: String, serializer: KSerializer<T>, value: T) {
        withContext(Dispatchers.IO) {
            Files.createDirectories(directory)
        }
        directory.resolve(fileName).writeText(json.encodeToString(serializer, value))
    }
}
