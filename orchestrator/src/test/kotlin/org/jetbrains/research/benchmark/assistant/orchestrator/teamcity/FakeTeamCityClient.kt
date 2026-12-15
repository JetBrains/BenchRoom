package org.jetbrains.research.benchmark.assistant.orchestrator.teamcity

import org.jetbrains.research.benchmark.assistant.orchestrator.auth.BasicAuthCredentials

/**
 * In-memory TeamCity: triggered builds get the numeric ids TeamCity would, `101`, `102`, ...; [builds] is what [fetchBuild]
 * answers, and a cancel records the build as canceled there, as TeamCity would.
 */
class FakeTeamCityClient : TeamCityClient {
    override val orchestratorBaseUrl = "https://orchestrator.test"
    override val serviceCredentials: BasicAuthCredentials.ServiceCredentials? = null
    override val buildConfigId = "test-build-configuration"

    val triggered = mutableListOf<Pair<String, List<TeamCityBuildParameter>>>()
    val canceled = mutableListOf<String>()
    val builds = mutableMapOf<String, TeamCityBuild>()
    var failCancel = false
    private var beforeNextTrigger: (suspend () -> Unit)? = null

    /** Runs [action] when the next build is triggered, before TeamCity answers: as if it happened meanwhile. */
    fun beforeNextTrigger(action: suspend () -> Unit) {
        beforeNextTrigger = action
    }

    override suspend fun triggerBuild(buildConfigId: String, parameters: List<TeamCityBuildParameter>): String {
        beforeNextTrigger?.also { beforeNextTrigger = null }?.invoke()
        val id = (101 + triggered.size).toString()
        triggered += id to parameters
        builds[id] = TeamCityBuild(state = "queued")
        return id
    }

    override suspend fun cancelBuild(buildId: String, comment: String) {
        check(!failCancel) { "TeamCity is unreachable" }
        canceled += buildId
        builds[buildId] = TeamCityBuild(state = "finished", status = "UNKNOWN", canceledInfo = TeamCityBuild.CanceledInfo(comment))
    }

    override suspend fun fetchBuild(buildId: String): TeamCityBuild? = builds[buildId]

    fun parameter(buildId: String, name: String): String? =
        triggered.single { it.first == buildId }.second.singleOrNull { it.name == name }?.value
}
