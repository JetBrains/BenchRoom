package org.jetbrains.research.benchmark.assistant.orchestrator.teamcity

/**
 * Pure construction of links into the TeamCity web UI (no network/auth), kept apart from
 * [TeamCityClient] so the REST layer can hand the frontend an "open in TeamCity" link for a
 * triggered build.
 */
object TeamCityUrls {
    /**
     * Permalink to a build's page by numeric build id. `viewLog.html?buildId=` is used because it
     * resolves for queued, running and finished builds alike, so the link stays valid from the
     * moment the build is enqueued (TeamCity returns the build id even while it sits in the queue).
     */
    fun buildUrl(baseUrl: String, buildId: String): String =
        "${baseUrl.trimEnd('/')}/viewLog.html?buildId=$buildId"
}
