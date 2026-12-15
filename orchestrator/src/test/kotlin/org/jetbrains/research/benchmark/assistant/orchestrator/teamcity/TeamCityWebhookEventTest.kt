package org.jetbrains.research.benchmark.assistant.orchestrator.teamcity

import org.jetbrains.research.benchmark.assistant.common.model.domain.BuildState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TeamCityWebhookEventTest {

    @Test
    fun `a successful finish is FINISHED`() {
        val update = TeamCityWebhookEvent("BUILD_FINISHED", TeamCityBuild(id = 1, status = "SUCCESS")).toBuildUpdate()

        assertEquals(BuildUpdate(BuildState.FINISHED), update)
    }

    @Test
    fun `a failed finish is FAILED with TeamCity's status text`() {
        val update = TeamCityWebhookEvent(
            "BUILD_FINISHED",
            TeamCityBuild(id = 1, status = "FAILURE", statusText = "Tests failed: 3"),
        ).toBuildUpdate()

        assertEquals(BuildUpdate(BuildState.FAILED, "Tests failed: 3"), update)
    }

    @Test
    fun `an interruption is CANCELED and names who canceled it`() {
        val update = TeamCityWebhookEvent(
            "BUILD_INTERRUPTED",
            TeamCityBuild(id = 1, canceledInfo = TeamCityBuild.CanceledInfo("wrong branch", TeamCityBuild.User("jdoe"))),
        ).toBuildUpdate()

        assertEquals(BuildUpdate(BuildState.CANCELED, "Canceled in TeamCity by jdoe: wrong branch"), update)
    }

    @Test
    fun `a build canceled in the queue is CANCELED`() {
        val update = TeamCityWebhookEvent(
            "BUILD_REMOVED_FROM_QUEUE",
            TeamCityBuild(id = 1, state = "finished", canceledInfo = TeamCityBuild.CanceledInfo(user = TeamCityBuild.User("jdoe"))),
        ).toBuildUpdate()

        assertEquals(BuildUpdate(BuildState.CANCELED, "Canceled in TeamCity by jdoe"), update)
    }

    @Test
    fun `a build that left the queue to start is RUNNING`() {
        val update = TeamCityWebhookEvent("BUILD_REMOVED_FROM_QUEUE", TeamCityBuild(id = 1, state = "running")).toBuildUpdate()

        assertEquals(BuildUpdate(BuildState.RUNNING), update)
    }

    @Test
    fun `a queue removal still showing the build as queued says nothing`() {
        assertNull(TeamCityWebhookEvent("BUILD_REMOVED_FROM_QUEUE", TeamCityBuild(id = 1, state = "queued")).toBuildUpdate())
    }

    @Test
    fun `agent events say nothing about a build`() {
        assertNull(TeamCityWebhookEvent("AGENT_REGISTRED", TeamCityBuild(id = 1)).toBuildUpdate())
    }

    @Test
    fun `a trimmed payload is parsed`() {
        val event = TeamCityWebhookEvent.parse("""{"eventType":"BUILD_STARTED","payload":{"id":9}}""")

        assertEquals(BuildUpdate(BuildState.RUNNING), event.toBuildUpdate())
        assertEquals(9L, event.payload?.id)
    }
}
