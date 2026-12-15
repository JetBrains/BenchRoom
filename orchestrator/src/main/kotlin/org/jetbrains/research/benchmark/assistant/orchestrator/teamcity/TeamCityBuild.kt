package org.jetbrains.research.benchmark.assistant.orchestrator.teamcity

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState

/**
 * The fields of TeamCity's REST `build` object the orchestrator reads. The same shape arrives as a
 * webhook payload and as the answer of `GET /app/rest/builds/id:<id>`; everything else is ignored.
 */
@Serializable
data class TeamCityBuild(
    val id: Long? = null,
    val buildTypeId: String? = null,
    /** `queued`, `running` or `finished`. */
    val state: String? = null,
    /** `SUCCESS`, `FAILURE` or `UNKNOWN`; TeamCity reports a canceled build as `UNKNOWN`. */
    val status: String? = null,
    val statusText: String? = null,
    val canceledInfo: CanceledInfo? = null,
) {
    @Serializable
    data class CanceledInfo(val text: String? = null, val user: User? = null)

    @Serializable
    data class User(val username: String? = null, val name: String? = null)

    /** The state this snapshot puts the build in, or null when it says nothing usable. */
    fun toBuildUpdate(): BuildUpdate? = when (state?.lowercase()) {
        "queued" -> BuildUpdate(BuildState.QUEUED)
        "running" -> BuildUpdate(BuildState.RUNNING)
        "finished" -> finishedUpdate()
        else -> null
    }

    private fun finishedUpdate(): BuildUpdate = when {
        canceledInfo != null -> BuildUpdate(BuildState.CANCELED, canceledMessage())
        status.equals("SUCCESS", ignoreCase = true) -> BuildUpdate(BuildState.FINISHED)
        else -> BuildUpdate(BuildState.FAILED, statusText?.takeIf { it.isNotBlank() } ?: "TeamCity build failed")
    }

    fun canceledMessage(): String {
        val by = canceledInfo?.user?.let { it.name ?: it.username }?.let { " by $it" } ?: ""
        val comment = canceledInfo?.text?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ""
        return "Canceled in TeamCity$by$comment"
    }
}

data class BuildUpdate(val state: BuildState, val message: String? = null)

/**
 * A TeamCity webhook request body: `{"eventType": "BUILD_STARTED", "payload": {...build...}}`.
 * See https://www.jetbrains.com/help/teamcity/teamcity-webhooks.html.
 */
@Serializable
data class TeamCityWebhookEvent(
    val eventType: String,
    val payload: TeamCityBuild? = null,
) {
    /** Null for events that are not about a build's lifecycle (agent events and the like). */
    fun toBuildUpdate(): BuildUpdate? {
        val build = payload ?: return null
        return when (eventType) {
            "BUILD_TYPE_ADDED_TO_QUEUE" -> BuildUpdate(BuildState.QUEUED)
            "BUILD_STARTED", "CHANGES_LOADED" -> BuildUpdate(BuildState.RUNNING)
            // Canceled builds never send BUILD_FINISHED, and a trimmed payload may omit canceledInfo.
            "BUILD_INTERRUPTED" -> BuildUpdate(BuildState.CANCELED, build.canceledMessage())
            "BUILD_FINISHED" -> build.copy(state = "finished").toBuildUpdate()
            // Undocumented (see JetBrains/teamcity-webhooks): sent for a build canceled while queued.
            // The payload's state says what became of it; a `queued` one may be read before the build
            // was marked running and arrive after BUILD_STARTED, so it must not move the build back.
            "BUILD_REMOVED_FROM_QUEUE" -> build.toBuildUpdate()?.takeUnless {
                // if teamcity says the build is removed from the queue and says that the current status is queued, we
                // don't trust it, ignore the update, because we think it's a timing issue
                it.state == BuildState.QUEUED
            }
            else -> null
        }
    }

    companion object {
        // TeamCity sends the full build object unless the webhook fields setting trims it, so unknown keys are expected.
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun parse(body: String): TeamCityWebhookEvent = json.decodeFromString(serializer(), body)
    }
}
