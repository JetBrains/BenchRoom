package org.jetbrains.research.benchmark.assistant.config

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import org.jetbrains.research.benchmark.assistant.orchestrator.client.OrchestratorHttpClient
import java.nio.file.Path

/**
 * Loads the configuration a pipeline invocation runs with, one stage at a time: [loadCommon] for
 * the wiring every invocation needs, then [loadSearch] / [loadValidation] from the branch that
 * actually runs that stage. Loading a stage the run does not carry fails with a clear error.
 */
interface ConfigLoader {
    suspend fun loadCommon(): CommonConfig
    suspend fun loadSearch(): SearchStageConfig
    suspend fun loadValidation(): ValidationStageConfig
}

/**
 * Loads configuration from a local config directory. A config directory always contains every
 * section, so both stages are loadable — which is what lets a local invocation run search and
 * validation in one process.
 *
 * @property configDir The directory containing the configuration files.
 */
class LocalConfigLoader(private val configDir: Path?) : ConfigLoader {
    // Keep reusable settings and per-run parameters separate in both loading modes.
    override suspend fun loadCommon(): CommonConfig =
        CommonConfig(
            main = MainConfig.load(configDir),
            params = RunParameters.load(configDir),
        )

    override suspend fun loadSearch(): SearchStageConfig {
        val params = RunParameters.load(configDir)
        return SearchStageConfig(
            main = MainConfig.load(configDir),
            params = params,
            commitSearch = CommitSearchConfig.load(configDir).narrowedTo(params),
            prSearch = PRSearchConfig.load(configDir).narrowedTo(params),
            repoSearch = RepoSearchConfig.load(configDir).narrowedTo(params),
            taskGeneration = TaskGenerationConfig.load(configDir),
        )
    }

    override suspend fun loadValidation(): ValidationStageConfig {
        val params = RunParameters.load(configDir)
        return ValidationStageConfig(
            main = MainConfig.load(configDir),
            params = params,
            executionValidation = ExecutionValidationConfig.load(configDir),
            docker = DockerConfig.load(configDir),
        )
    }
}

/**
 * Loads configuration from the OrchestratorService. The orchestrator returns the config typed
 * to the run — exactly the sections the run was started with — so only the stages the run's type
 * covers are loadable.
 *
 * Each load call goes through [orchestratorClient], so pass a `CachedOrchestratorHttpClient` to
 * have the config fetched once per pipeline run instead of once per stage.
 *
 * @property pipelineRunId The ID of the pipeline run to retrieve the configuration for.
 */
class RemoteConfigLoader(
    private val pipelineRunId: String,
    private val orchestratorClient: OrchestratorHttpClient,
) : ConfigLoader {

    private suspend fun runConfig(): RunConfig =
        orchestratorClient.getConfig(pipelineRunId) ?: throw RuntimeException(
            "Failed to fetch configuration from Orchestrator with pipeline run id: $pipelineRunId"
        )

    override suspend fun loadCommon(): CommonConfig {
        val config = runConfig()
        return CommonConfig(main = config.main, params = config.params)
    }

    override suspend fun loadSearch(): SearchStageConfig =
        when (val config = runConfig()) {
            is SearchConfigSections -> SearchStageConfig(
                main = config.main,
                params = config.params,
                commitSearch = config.commitSearch,
                prSearch = config.prSearch,
                repoSearch = config.repoSearch,
                taskGeneration = config.taskGeneration,
            )
            else -> error("Pipeline run '$pipelineRunId' is loaded as a search run, but its config carries no search sections")
        }

    override suspend fun loadValidation(): ValidationStageConfig =
        when (val config = runConfig()) {
            is ValidationConfigSections -> ValidationStageConfig(
                main = config.main,
                params = config.params,
                executionValidation = config.executionValidation,
                docker = config.docker,
            )
            else -> error("Pipeline run '$pipelineRunId' is loaded as a validation run, but its config carries no validation sections")
        }
}
