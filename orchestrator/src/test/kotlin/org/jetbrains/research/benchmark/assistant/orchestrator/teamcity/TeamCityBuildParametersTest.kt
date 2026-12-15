package org.jetbrains.research.benchmark.assistant.orchestrator.teamcity

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.AgentProfile
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.BasicAuthCredentials
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunEnvParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * Verifies the env-var payload the default trigger methods build from [RunEnvParameters]. The service
 * unit tests mock [TeamCityClient], so they never run `toBuildParameters()` — this does, through a
 * fake that captures whatever `triggerBuild` receives (no network, no files).
 */
class TeamCityBuildParametersTest {
    private companion object {
        const val DEFAULT_BUILD_CONFIG_ID = "example-build-configuration"
        const val OPERATOR_BUILD_CONFIG_ID = "operator-build-configuration"
    }

    private class CapturingTeamCityClient(
        override val buildConfigId: String = DEFAULT_BUILD_CONFIG_ID,
    ) : TeamCityClient {
        override val orchestratorBaseUrl = "https://orchestrator.test"
        override val serviceCredentials: BasicAuthCredentials.ServiceCredentials? = null
        var triggeredConfigId: String? = null
        var parameters: List<TeamCityBuildParameter> = emptyList()

        override suspend fun triggerBuild(
            buildConfigId: String,
            parameters: List<TeamCityBuildParameter>,
        ): String {
            triggeredConfigId = buildConfigId
            this.parameters = parameters
            return "tc-build-1"
        }

        override suspend fun cancelBuild(buildId: String, comment: String) = Unit

        override suspend fun fetchBuild(buildId: String): TeamCityBuild? = null
    }

    @Test
    fun `builds go to the configured build configuration`() = runTest {
        val client = CapturingTeamCityClient(buildConfigId = OPERATOR_BUILD_CONFIG_ID)

        client.triggerValidationBuild("run-1", "batch-1", RunEnvParameters(litellmToken = SecretToken("ll-key")), AgentProfile.STANDARD)

        assertEquals(OPERATOR_BUILD_CONFIG_ID, client.triggeredConfigId)
    }

    private fun List<TeamCityBuildParameter>.asMap(): Map<String, String> = associate { it.name to it.value }

    @Test
    fun `search build forwards every provided setting as an env parameter`() = runTest {
        val client = CapturingTeamCityClient()

        client.triggerSearchBuild(
            pipelineRunId = "run-1",
            envParameters = RunEnvParameters(
                githubToken = SecretToken("gh-tok"),
                litellmToken = SecretToken("ll-key"),
                litellmBaseUrl = "https://litellm.test/",
                youtrackToken = SecretToken("yt-tok"),
                jiraToken = SecretToken("jira-tok"),
            ),
        )

        assertEquals(DEFAULT_BUILD_CONFIG_ID, client.triggeredConfigId)
        val params = client.parameters.asMap()
        assertEquals("ll-key", params["env.LITELLM_API_KEY"])
        assertEquals("https://litellm.test/", params["env.LITELLM_BASE_URL"])
        assertEquals("gh-tok", params["env.GITHUB_TOKEN"])
        assertEquals("yt-tok", params["env.YOUTRACK_TOKEN"])
        assertEquals("jira-tok", params["env.JIRA_TOKEN"])
        assertEquals("search", params["run_type"])
        assertEquals("run-1", params["pipeline_run_id"])
        assertEquals("https://orchestrator.test", params["env.ORCHESTRATOR_BASE_URL"])
    }

    @Test
    fun `blank provider values are omitted`() = runTest {
        val client = CapturingTeamCityClient()

        client.triggerSearchBuild(
            pipelineRunId = "run-2",
            envParameters = RunEnvParameters(),
        )

        val params = client.parameters.asMap()
        // Blank values are omitted entirely (not sent as empty env vars):
        assertFalse(params.containsKey("env.LITELLM_API_KEY"))
        assertFalse(params.containsKey("env.LITELLM_BASE_URL"))
        assertFalse(params.containsKey("env.GITHUB_TOKEN"))
        assertFalse(params.containsKey("env.YOUTRACK_TOKEN"))
        assertFalse(params.containsKey("env.JIRA_TOKEN"))
    }

    /**
     * A blank provider value must stay absent so the build configuration can retain its own setting.
     */
    @Test
    fun `LiteLLM key and endpoint are forwarded`() = runTest {
        val client = CapturingTeamCityClient()

        client.triggerSearchBuild(
            pipelineRunId = "run-4",
            envParameters = RunEnvParameters(
                litellmToken = SecretToken("ll-only"),
                litellmBaseUrl = "https://litellm.example.invalid",
            ),
        )

        val params = client.parameters.asMap()
        assertEquals("ll-only", params["env.LITELLM_API_KEY"])
        assertEquals("https://litellm.example.invalid", params["env.LITELLM_BASE_URL"])
    }

    @Test
    fun `validation build adds the batch id and validation run type`() = runTest {
        val client = CapturingTeamCityClient()

        client.triggerValidationBuild(
            pipelineRunId = "run-3",
            validationBatchId = "batch-9",
            envParameters = RunEnvParameters(litellmToken = SecretToken("ll-key")),
            agentProfile = AgentProfile.STANDARD,
        )

        val params = client.parameters.asMap()
        assertEquals("validation", params["run_type"])
        assertEquals("run-3", params["pipeline_run_id"])
        assertEquals("batch-9", params["batch_id"])
        assertEquals("ll-key", params["env.LITELLM_API_KEY"])
        assertEquals("https://orchestrator.test", params["env.ORCHESTRATOR_BASE_URL"])
    }


    @Test
    fun `a standard validation build leaves the agent parameters to the build configuration's defaults`() = runTest {
        val client = CapturingTeamCityClient()

        client.triggerValidationBuild("run-1", "batch-1", RunEnvParameters(litellmToken = SecretToken("ll-key")), AgentProfile.STANDARD)

        val params = client.parameters.asMap()
        assertFalse("agent_profile" in params)
    }

    @Test
    fun `smoke run enables the deterministic collection pipeline mode`() = runTest {
        val client = CapturingTeamCityClient()

        client.triggerSearchBuild(
            pipelineRunId = "smoke-run",
            envParameters = RunEnvParameters(smokeMode = true),
        )

        assertEquals("true", client.parameters.asMap()["env.BENCHROOM_SMOKE_MODE"])
    }
}
