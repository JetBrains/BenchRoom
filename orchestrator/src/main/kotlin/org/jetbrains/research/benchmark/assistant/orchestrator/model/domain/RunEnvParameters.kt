package org.jetbrains.research.benchmark.assistant.orchestrator.model.domain

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonIgnoreUnknownKeys

/**
 * All per-request inputs a user supplies for a run: the secret credentials plus the non-secret
 * run parameters, bundled into one object so future parameters can be added as fields here without
 * threading new parameters through the service / TeamCity client.
 *
 * It is request-scoped and forwarded once to the worker; token fields are [SecretToken]s
 * (masked, never persisted). Every field
 * is optional and resolved against the orchestrator's environment (see
 * `OrchestratorService.resolveRunEnvParameters`): the mandatory ones are the LiteLLM credential and,
 * for search builds, the GitHub and YouTrack tokens when the config reads those
 * services; every other value is omitted from the build when it resolves blank, so the build
 * configuration's own value applies.
 *
 * Docker Hub and Google Artifact Registry credentials are not request inputs at all: only
 * the TeamCity build configuration's own values are used.
 *
 * Unknown keys are ignored here, unlike in the rest of a request body: the frontend sends every token
 * saved in the browser, so a token the frontend once offered but this orchestrator does not know (one
 * since removed, or one from a newer frontend) would otherwise make every run request fail.
 */
@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class RunEnvParameters(
    val githubToken: SecretToken = SecretToken(""),
    val litellmToken: SecretToken = SecretToken(""),
    val litellmBaseUrl: String = "",
    val youtrackToken: SecretToken = SecretToken(""),
    val jiraToken: SecretToken = SecretToken(""),
    // Internal Orchestrator-to-TeamCity control; clients select it only through the guarded
    // top-level smokeMode request field.
    @Transient
    val smokeMode: Boolean = false,
)
