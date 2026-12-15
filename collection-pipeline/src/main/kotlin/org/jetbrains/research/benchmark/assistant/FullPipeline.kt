package org.jetbrains.research.benchmark.assistant

import org.jetbrains.research.benchmark.assistant.config.ValidationStageConfig
import org.jetbrains.research.benchmark.assistant.search.stage.storage.InMemorySearchStageStorage
import org.jetbrains.research.benchmark.assistant.execution.queueDatasetForBake
import org.jetbrains.research.benchmark.assistant.execution.storage.ValidationStorage
import org.jetbrains.research.benchmark.assistant.execution.storage.RemoteValidationStorage
import org.jetbrains.research.benchmark.assistant.execution.storage.LocalValidationStorage
import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.main
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.optional
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.enum
import com.github.ajalt.clikt.parameters.types.path
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationMemoryStorage
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.FileSystemExecutionValidationMemoryStorage
import org.jetbrains.research.benchmark.assistant.artifacts.ArtifactManager
import org.jetbrains.research.benchmark.assistant.artifacts.GitArtifactManager
import org.jetbrains.research.benchmark.assistant.util.Const
import org.jetbrains.research.benchmark.assistant.util.CredentialRejectedException
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MainConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DatasetType
import org.jetbrains.research.benchmark.assistant.config.LocalConfigLoader
import org.jetbrains.research.benchmark.assistant.config.RemoteConfigLoader
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RunType
import org.jetbrains.research.benchmark.assistant.orchestrator.client.CachedOrchestratorHttpClient
import org.jetbrains.research.benchmark.assistant.orchestrator.client.OrchestratorHttpClient
import org.jetbrains.research.benchmark.assistant.orchestrator.client.OrchestratorHttpClientImpl
import org.jetbrains.research.benchmark.assistant.execution.RemoteExecutionValidationMemoryStorage
import org.jetbrains.research.benchmark.assistant.execution.executionProcess
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import org.jetbrains.research.benchmark.assistant.search.searchProcess
import org.jetbrains.research.benchmark.assistant.smoke.SMOKE_MODE_ENV
import org.jetbrains.research.benchmark.assistant.smoke.smokeSearchProcess
import org.jetbrains.research.benchmark.assistant.smoke.smokeValidationProcess
import org.jetbrains.research.benchmark.assistant.search.stage.storage.FileSystemSearchStageStorage
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.statistics.ExecutionStatsWriter
import org.jetbrains.research.benchmark.assistant.statistics.InMemoryExecutionStatsCollector
import org.jetbrains.research.benchmark.assistant.statistics.InMemorySearchStatsCollector
import org.jetbrains.research.benchmark.assistant.statistics.SearchStatsWriter
import org.jetbrains.research.benchmark.assistant.statistics.WritingExecutionStatsCollector
import org.jetbrains.research.benchmark.assistant.statistics.WritingSearchStatsCollector
import org.jetbrains.research.benchmark.assistant.util.promptexecutor.createLiteLLMPromptExecutor
import java.nio.file.Path
import org.jetbrains.research.benchmark.assistant.tasks.DatasetWriter
import org.jetbrains.research.benchmark.assistant.dataset.ReplacingHarborTaskWriter
import org.jetbrains.research.benchmark.assistant.dataset.AtomicJsonDatasetWriter
import java.nio.file.Paths
import java.time.LocalDateTime
import kotlin.io.path.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.notExists
import kotlin.io.path.writeText

fun main(args: Array<String>) = FullPipelineCommand().main(args)

class FullPipelineCommand : CliktCommand(name = "full-pipeline") {
    private val configDir by argument(help = "Path to the config directory (local mode)").path().optional()
    private val runId by option("--run-id", help = "Pipeline run id (remote mode)")
    private val batchId by option("--batch-id", help = "Validation batch id (remote mode)")
    private val runTypeOption by option(
        "--run-type",
        help = "Which stages to run: ${RunType.entries.joinToString(", ") { it.name.lowercase() }} " +
            "(default: ${RunType.SEARCH_VALIDATE.name.lowercase()})",
    ).enum<RunType>(ignoreCase = true)

    // Superseded by --run-type. Kept hidden so a TeamCity build configuration still passing the
    // old flags keeps working until it is migrated to `--run-type %run_type%`; remove both once
    // no caller passes them.
    private val searchFlag by option("--search", hidden = true).flag()
    private val validationFlag by option("--validation", hidden = true).flag()

    override fun run() = runBlocking {
        val smokeMode = System.getenv(SMOKE_MODE_ENV).toBoolean()
        if (!smokeMode) {
            reportingRejectedCredential(teamCityBuildId(), OrchestratorHttpClientImpl::fromEnvironment) {
                runFullPipeline(
                    runId = runId,
                    batchId = batchId,
                    configDir = configDir,
                    runType = resolveRunType(runTypeOption, searchFlag, validationFlag),
                )
            }
            return@runBlocking
        }

        val buildId = teamCityBuildId() ?: error("$SMOKE_MODE_ENV requires TEAMCITY_BUILD_ID")
        val completionClient = OrchestratorHttpClientImpl.fromEnvironment()
        try {
            runFullPipeline(
                runId = runId,
                batchId = batchId,
                configDir = configDir,
                runType = resolveRunType(runTypeOption, searchFlag, validationFlag),
            )
            check(completionClient.updateBuildStatus(buildId, BuildState.FINISHED)) {
                "Orchestrator did not accept status update for TeamCity build '$buildId'"
            }
        } catch (failure: Throwable) {
            runCatching {
                completionClient.updateBuildStatus(
                    buildId,
                    BuildState.FINISHED,
                    failure.message ?: failure::class.simpleName,
                )
            }
            throw failure
        }
    }
}

/**
 * An explicit `--run-type` always wins. The legacy flags are read only as a fallback, and keep the
 * meaning they had before the run type existed: either both of them or neither means both stages.
 */
internal fun resolveRunType(runType: RunType?, searchFlag: Boolean, validationFlag: Boolean): RunType =
    runType ?: when {
        searchFlag && !validationFlag -> RunType.SEARCH
        validationFlag && !searchFlag -> RunType.VALIDATION
        else -> RunType.SEARCH_VALIDATE
    }

/** Declared on the TeamCity build configuration as env.TEAMCITY_BUILD_ID = %teamcity.build.id%; absent in local runs. */
private fun teamCityBuildId(): String? = System.getenv("TEAMCITY_BUILD_ID")?.takeIf(String::isNotBlank)

/**
 * Runs [pipeline] and, when a service rejected a credential, records the rejection as how build [buildId] ended before
 * rethrowing it. TeamCity's status for the failed build does not say why it failed, and the orchestrator keeps the
 * first ending it hears of, so this puts the name of the rejected token on the run page.
 */
internal suspend fun reportingRejectedCredential(
    buildId: String?,
    orchestratorClient: () -> OrchestratorHttpClient,
    pipeline: suspend () -> Unit,
) {
    try {
        pipeline()
    } catch (rejection: CredentialRejectedException) {
        if (buildId != null) report(rejection, buildId, orchestratorClient)
        throw rejection
    }
}

// A failed report must not replace the rejection: the build log has to show what stopped the run.
private suspend fun report(rejection: CredentialRejectedException, buildId: String, orchestratorClient: () -> OrchestratorHttpClient) {
    try {
        orchestratorClient().updateBuildStatus(buildId, BuildState.FINISHED, rejection.message)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        rejection.addSuppressed(e)
    }
}

private suspend fun runFullPipeline(
    runId: String?,
    batchId: String?,
    configDir: Path?,
    runType: RunType,
): Unit = coroutineScope {
    val enableSearch = runType == RunType.SEARCH || runType == RunType.SEARCH_VALIDATE
    val enableValidation = runType == RunType.VALIDATION || runType == RunType.SEARCH_VALIDATE
    val orchestratorHttpClient: OrchestratorHttpClient = CachedOrchestratorHttpClient(
        delegate = OrchestratorHttpClientImpl.fromEnvironment(),
    )
    if (System.getenv(SMOKE_MODE_ENV).toBoolean()) {
        requireNotNull(runId) { "$SMOKE_MODE_ENV requires a remote pipeline run id" }
        val storage = remoteRunStorage(runId, batchId, orchestratorHttpClient).validation
        if (enableSearch) smokeSearchProcess(runId, storage)
        if (enableValidation) smokeValidationProcess(storage)
        return@coroutineScope
    }
    val configLoader = resolveConfigLoader(runId, configDir, orchestratorHttpClient)
    val commonConfig = configLoader.loadCommon()
    val mainConfig = commonConfig.main
    val datasetPath = Path(commonConfig.params.datasetPath)
    val promptExecutor = createLiteLLMPromptExecutor()
    initDataset(datasetPath, mainConfig.datasetType)
    val validationStageConfig = if (enableValidation) configLoader.loadValidation() else null
    // Shared by search and validation, so created once, outside the branches: the search puts the tasks it finds in the
    // validation queue, which validation claims them from.
    val runStorage = if (runId != null) {
        remoteRunStorage(runId, batchId, orchestratorHttpClient, validationStageConfig)
    } else {
        localRunStorage(datasetPath, mainConfig.datasetType, validationStageConfig)
    }
    val artifactsConfig = mainConfig.artifacts
    val artifactManager = resolveArtifactManager(mainConfig, datasetPath)

    artifactManager?.pullArtifacts(artifactsConfig!!.tag)

    val pipelineStart = LocalDateTime.now()

    val searchProcessJob = if (enableSearch) {
        val searchStageConfig = configLoader.loadSearch()
        val searchStatsCollector = WritingSearchStatsCollector(
            delegate = InMemorySearchStatsCollector(),
            outputPath = SearchStatsWriter.defaultOutputPath(pipelineStart),
        )
        launch {
            searchProcess(
                searchStageConfig = searchStageConfig,
                storage = runStorage.search,
                validationStorage = runStorage.validation,
                statsCollector = searchStatsCollector,
                executor = promptExecutor,
            )
            artifactManager?.pushArtifacts(artifactsConfig!!.tag, "Search process finished")
        }
    } else null

    val validationProcessJob = if (validationStageConfig != null) {
        val executionValidationMemoryStorage = resolveExecutionValidationMemoryStorage(runId, orchestratorHttpClient)
        val executionStatsCollector = WritingExecutionStatsCollector(
            delegate = InMemoryExecutionStatsCollector(),
            outputPath = ExecutionStatsWriter.defaultOutputPath(pipelineStart),
        )
        launch {
            executionProcess(
                validationStageConfig = validationStageConfig,
                storage = runStorage.validation,
                memoryStorage = executionValidationMemoryStorage,
                searchProcessIsFinished = {
                    searchProcessJob == null || searchProcessJob.isActive.not()
                },
                onValidationComplete = { result ->
                    var pushMessage = "Task validation finished: ${result.taskId}. Accepted: ${result.success}."
                    if (result.errorMessage != null) pushMessage += "\n\nError: ${result.errorMessage}"
                    artifactManager?.pushArtifacts(artifactsConfig!!.tag, pushMessage)
                },
                statsCollector = executionStatsCollector,
                executor = promptExecutor,
            )
        }
    } else null

    searchProcessJob?.join()
    validationProcessJob?.join()

    artifactManager?.pushArtifacts(artifactsConfig!!.tag, "Collection pipeline finished")
}


internal fun taskWriterFor(datasetType: DatasetType): DatasetWriter = when (datasetType) {
    DatasetType.JSON -> AtomicJsonDatasetWriter
    DatasetType.HARBOR -> ReplacingHarborTaskWriter
}

/** Where a run keeps its work: the queues between the search stages, and the validation queue the search fills and validation empties. */
private class RunStorage(val search: SearchStorage, val validation: ValidationStorage)

/**
 * A local run keeps everything in its files, one set for both: their lock orders the search's writes and validation's.
 * A run that bakes an input dataset finds the dataset's tasks already waiting for the bake.
 */
private suspend fun localRunStorage(datasetPath: Path, datasetType: DatasetType, validationStageConfig: ValidationStageConfig?): RunStorage {
    val files = FileSystemSearchStageStorage(datasetPath = datasetPath, datasetWriter = taskWriterFor(datasetType))
    validationStageConfig?.params?.bakeInputDatasetPath?.let { inputDataset ->
        queueDatasetForBake(Path(inputDataset), files, isDockerInDocker = validationStageConfig.docker.isDockerInDocker)
    }
    return RunStorage(search = files, validation = LocalValidationStorage(files))
}

/**
 * A remote run keeps the search's queues in memory, for this build only, and its tasks on the orchestrator. It can't
 * bake an input dataset: the orchestrator has no rows for tasks that come from a file.
 */
private fun remoteRunStorage(
    runId: String,
    batchId: String?,
    orchestratorHttpClient: OrchestratorHttpClient,
    validationStageConfig: ValidationStageConfig? = null,
): RunStorage {
    require(validationStageConfig?.params?.bakeInputDatasetPath == null) { "Only a local run can bake an input dataset" }
    return RunStorage(
        search = InMemorySearchStageStorage(),
        validation = RemoteValidationStorage(batchId = batchId, pipelineRunId = runId, orchestratorClient = orchestratorHttpClient),
    )
}

private fun initDataset(path: Path, datasetType: DatasetType) {
    path.parent?.createDirectories()
    if (path.notExists()) {
        when (datasetType) {
            DatasetType.JSON -> path.writeText("[]")
            DatasetType.HARBOR -> path.createDirectories()
        }
    }
}

private fun resolveExecutionValidationMemoryStorage(
    runId: String?,
    orchestratorHttpClient: OrchestratorHttpClient,
): ExecutionValidationMemoryStorage {
    return if (runId != null) {
        RemoteExecutionValidationMemoryStorage(orchestratorHttpClient)
    } else {
        FileSystemExecutionValidationMemoryStorage(
            Paths.get(Const.projectRoot, Const.Memory.MEMORY_ROOT, "execution-validation")
        )
    }
}

private fun resolveConfigLoader(
    runId: String?,
    configDir: Path?,
    orchestratorHttpClient: OrchestratorHttpClient,
) = if (runId != null) {
    RemoteConfigLoader(runId, orchestratorHttpClient)
} else {
    LocalConfigLoader(configDir)
}

private fun resolveArtifactManager(mainConfig: MainConfig, datasetPath: Path): ArtifactManager? =
    mainConfig.artifacts?.let {
        GitArtifactManager(Paths.get(System.getProperty("user.dir")), datasetPath.parent)
    }
