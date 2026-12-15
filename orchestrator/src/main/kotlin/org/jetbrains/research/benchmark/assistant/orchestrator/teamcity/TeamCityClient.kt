package org.jetbrains.research.benchmark.assistant.orchestrator.teamcity

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.AgentProfile
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RunType
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.BasicAuthCredentials
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunEnvParameters

/**
 * Minimal interface for TeamCity operations needed by the orchestrator.
 * Isolated behind this interface so the implementation can be swapped (e.g., for testing).
 */
interface TeamCityClient {

    /**
     * Public base URL of the orchestrator that triggered the build. Passed to every build as
     * `env.ORCHESTRATOR_BASE_URL` so the pipeline worker calls back to the environment
     * that started it, instead of the default baked into the TeamCity build configuration.
     */
    val orchestratorBaseUrl: String

    /**
     * Credentials the TC pipeline worker should use to authenticate against the orchestrator.
     * Passed as ORCHESTRATOR_SERVICE_TEAMCITY_USER / ORCHESTRATOR_SERVICE_TEAMCITY_PASSWORD so
     * the worker picks them up via the same ORCHESTRATOR_SERVICE_<NAME>_USER/PASSWORD pattern.
     */
    val serviceCredentials: BasicAuthCredentials.ServiceCredentials?

    /** The build configuration every run is triggered on (`TEAMCITY_BUILD_CONFIG_ID`). */
    val buildConfigId: String

    suspend fun triggerValidationBuild(
        pipelineRunId: String,
        validationBatchId: String,
        envParameters: RunEnvParameters,
        agentProfile: AgentProfile,
    ): String = triggerBuild(
        buildConfigId = buildConfigId,
        parameters = envParameters.toBuildParameters() + listOf(
            TeamCityBuildParameter("env.ORCHESTRATOR_BASE_URL", orchestratorBaseUrl),
            TeamCityBuildParameter("run_type", RunType.VALIDATION.name.lowercase()),
            TeamCityBuildParameter("pipeline_run_id", pipelineRunId),
            TeamCityBuildParameter("batch_id", validationBatchId),
        ) + agentProfile.toBuildParameters() + serviceBuildParameters()
    )

    suspend fun triggerSearchBuild(
        pipelineRunId: String,
        envParameters: RunEnvParameters,
    ): String = triggerBuild(
        buildConfigId = buildConfigId,
        parameters = envParameters.toBuildParameters() + listOf(
            TeamCityBuildParameter("env.ORCHESTRATOR_BASE_URL", orchestratorBaseUrl),
            TeamCityBuildParameter("run_type", RunType.SEARCH.name.lowercase()),
            TeamCityBuildParameter("pipeline_run_id", pipelineRunId),
        ) + serviceBuildParameters()
    )

    /** The public build configuration defaults to its standard agent requirements. */
    private fun AgentProfile.toBuildParameters(): List<TeamCityBuildParameter> = emptyList()

    private fun serviceBuildParameters(): List<TeamCityBuildParameter> =
        serviceCredentials?.let { credentials ->
            listOf(
                TeamCityBuildParameter("env.ORCHESTRATOR_SERVICE_TEAMCITY_USER", credentials.username),
                TeamCityBuildParameter("env.ORCHESTRATOR_SERVICE_TEAMCITY_PASSWORD", credentials.password.reveal()),
            )
        } ?: emptyList()

    /**
     * Maps the run's env parameters to TeamCity build parameters. The plaintext token values
     * are revealed only here, at the point they are placed into the build parameters;
     *
     * Every token is omitted when it resolved blank. A blank one must not be sent as an empty env var: the pipeline reads the
     * environment before its own secret properties, so an empty value shadows whatever the build
     * agent holds instead of falling back to it.
     */
    private fun RunEnvParameters.toBuildParameters(): List<TeamCityBuildParameter> = buildList {
        if (!litellmToken.isBlank()) add(TeamCityBuildParameter("env.LITELLM_API_KEY", litellmToken.reveal()))
        if (litellmBaseUrl.isNotBlank()) add(TeamCityBuildParameter("env.LITELLM_BASE_URL", litellmBaseUrl))
        if (!githubToken.isBlank()) add(TeamCityBuildParameter("env.GITHUB_TOKEN", githubToken.reveal()))
        if (!youtrackToken.isBlank()) add(TeamCityBuildParameter("env.YOUTRACK_TOKEN", youtrackToken.reveal()))
        if (!jiraToken.isBlank()) add(TeamCityBuildParameter("env.JIRA_TOKEN", jiraToken.reveal()))
        if (smokeMode) add(TeamCityBuildParameter("env.BENCHROOM_SMOKE_MODE", "true"))
    }

    /**
     * Trigger a build on TeamCity.
     *
     * @param buildConfigId The TeamCity build configuration ID supplied by the operator
     * @param parameters Key-value parameters to pass to the build
     * @return The TeamCity build ID of the triggered build
     */
    suspend fun triggerBuild(buildConfigId: String, parameters: List<TeamCityBuildParameter>): String

    /**
     * Stops the build whether it still waits in the queue or already runs on an agent.
     * TeamCity answers a build that already ended with an error, which surfaces as an exception.
     */
    suspend fun cancelBuild(buildId: String, comment: String)

    /** The build as TeamCity sees it now, or null when TeamCity does not know the id. */
    suspend fun fetchBuild(buildId: String): TeamCityBuild?

}
