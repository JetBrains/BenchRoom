package org.jetbrains.research.benchmark.assistant.config

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import java.nio.file.Path
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*

@OptIn(ExperimentalSerializationApi::class)
private val caseInsensitiveJson = Json { decodeEnumsCaseInsensitive = true }

suspend fun RunParameters.Companion.load(configDir: Path?): RunParameters =
    loadConfig(envVarName = "RUN_PARAMETERS", configPath = configDir?.resolve("run.json"), caseInsensitiveJson)

suspend fun MainConfig.Companion.load(configDir: Path?): MainConfig =
    loadConfig(envVarName = "MAIN_CONFIG", configPath = configDir?.resolve("main.json"), caseInsensitiveJson)

suspend fun CommitSearchConfig.Companion.load(configDir: Path?): CommitSearchConfig.Search =
    loadConfig(envVarName = "COMMIT_SEARCH_CONFIG", configPath = configDir?.resolve("commitsearch.json"), caseInsensitiveJson)

suspend fun PRSearchConfig.Companion.load(configDir: Path?): PRSearchConfig.Search =
    loadConfig(envVarName = "PR_SEARCH_CONFIG", configPath = configDir?.resolve("prsearch.json"), caseInsensitiveJson)

suspend fun RepoSearchConfig.Companion.load(configDir: Path?): RepoSearchConfig.Search =
    loadConfig(envVarName = "REPO_SEARCH_CONFIG", configPath = configDir?.resolve("reposearch.json"), caseInsensitiveJson)

suspend fun TaskGenerationConfig.Companion.load(configDir: Path?): TaskGenerationConfig =
    loadConfig(envVarName = "TASK_GENERATION_CONFIG", configPath = configDir?.resolve("taskgeneration.json"), caseInsensitiveJson)

suspend fun ExecutionValidationConfig.Companion.load(configDir: Path?): ExecutionValidationConfig =
    loadConfig(envVarName = "EXECUTION_VALIDATION_CONFIG", configPath = configDir?.resolve("executionvalidation.json"), caseInsensitiveJson)

suspend fun DockerConfig.Companion.load(configDir: Path?): DockerConfig =
    loadConfig(envVarName = "DOCKER_CONFIG", configPath = configDir?.resolve("docker.json"), caseInsensitiveJson)

suspend fun QualityGateConfig.Companion.load(configDir: Path?): QualityGateConfig =
    loadConfig(envVarName = "QUALITY_GATE_CONFIG", configPath = configDir?.resolve("quality.json"), caseInsensitiveJson)

