package org.jetbrains.research.benchmark.assistant.orchestrator.teamcity

import kotlin.test.Test
import kotlin.test.assertEquals

class TeamCityUrlsTest {

    @Test
    fun `builds a viewLog permalink from the base url and build id`() {
        assertEquals(
            "https://tc.example.com/viewLog.html?buildId=12345",
            TeamCityUrls.buildUrl("https://tc.example.com", "12345"),
        )
    }

    @Test
    fun `trims a trailing slash on the base url so the path is not doubled`() {
        assertEquals(
            "https://tc.example.com/viewLog.html?buildId=42",
            TeamCityUrls.buildUrl("https://tc.example.com/", "42"),
        )
    }
}
