package org.jetbrains.research.benchmark.assistant.orchestrator.teamcity

import org.jetbrains.research.benchmark.assistant.orchestrator.auth.BasicAuthCredentials
import org.slf4j.LoggerFactory
import java.util.UUID

/**
 * No-op [TeamCityClient] used when TeamCity integration is disabled (local-only dev).
 * Returns a random UUID per call and only logs — no network traffic.
 *
 * Operators then run the pipeline worker locally with the returned --run-id / --batch-id
 * and the worker drives task state via the orchestrator REST API.
 */
class NoopTeamCityClient(
    override val orchestratorBaseUrl: String,
    override val serviceCredentials: BasicAuthCredentials.ServiceCredentials? = null,
    override val buildConfigId: String = "local-noop",
) : TeamCityClient {
    private val logger = LoggerFactory.getLogger(NoopTeamCityClient::class.java)

    override suspend fun triggerBuild(buildConfigId: String, parameters: List<TeamCityBuildParameter>): String {
        val fakeBuildId = UUID.randomUUID().toString()
        logger.info("TeamCity disabled; pretending to trigger configId=$buildConfigId (fakeBuildId=$fakeBuildId)")
        return fakeBuildId
    }

    override suspend fun cancelBuild(buildId: String, comment: String) {
        logger.info("TeamCity disabled; pretending to cancel build $buildId ($comment)")
    }

    // A fake build id is unknown to TeamCity by definition; local workers report their own state.
    override suspend fun fetchBuild(buildId: String): TeamCityBuild? = null
}
