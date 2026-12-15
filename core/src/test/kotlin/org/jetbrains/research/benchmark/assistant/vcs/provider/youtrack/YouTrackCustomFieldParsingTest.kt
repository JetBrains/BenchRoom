package org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack.response.YouTrackIssueResponse
import kotlin.test.Test
import kotlin.test.assertEquals

class YouTrackCustomFieldParsingTest {

    private companion object {
        const val TEST_ISSUE_ID = "TEST-17954"
    }

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `can parse custom field with single value object`() = runTest {
        val jsonString = """
            {
                "id": "$TEST_ISSUE_ID",
                "summary": "Title",
                "customFields": [
                    {
                        "name": "Type",
                        "value": {"name": "Task"}
                    }
                ]
            }
        """.trimIndent()

        val response = json.decodeFromString(YouTrackIssueResponse.serializer(), jsonString)

        assertEquals(TEST_ISSUE_ID, response.id)
        assertEquals("Title", response.summary)
        assertEquals(1, response.customFields.size)
        assertEquals("Type", response.customFields[0].name)
        assertEquals("Task", response.customFields[0].value)
    }

    @Test
    fun `can parse custom field with array value returns null`() = runTest {
        val jsonString = """
            {
                "id": "$TEST_ISSUE_ID",
                "summary": "Title",
                "customFields": [
                    {
                        "name": "Type",
                        "value": [
                            {"name": "Task"}
                        ]
                    }
                ]
            }
        """.trimIndent()

        val response = json.decodeFromString(YouTrackIssueResponse.serializer(), jsonString)

        assertEquals(TEST_ISSUE_ID, response.id)
        assertEquals("Title", response.summary)
        assertEquals(1, response.customFields.size)
        assertEquals("Type", response.customFields[0].name)
        assertEquals(null, response.customFields[0].value)
    }

    @Test
    fun `can parse custom field with null value`() = runTest {
        val jsonString = """
            {
                "id": "$TEST_ISSUE_ID",
                "summary": "Title",
                "customFields": [
                    {
                        "name": "Type",
                        "value": null
                    }
                ]
            }
        """.trimIndent()

        val response = json.decodeFromString(YouTrackIssueResponse.serializer(), jsonString)

        assertEquals(TEST_ISSUE_ID, response.id)
        assertEquals("Title", response.summary)
        assertEquals(1, response.customFields.size)
        assertEquals("Type", response.customFields[0].name)
        assertEquals(null, response.customFields[0].value)
    }
}
