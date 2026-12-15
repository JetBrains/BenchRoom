package org.jetbrains.research.benchmark.assistant.vcs.provider.jira

import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.vcs.provider.jira.response.JiraIssueResponse
import kotlin.test.Test
import kotlin.test.assertEquals

class JiraTextParsingTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `can parse a wiki markup description`() {
        val response = json.decodeFromString(
            JiraIssueResponse.serializer(),
            """
            {
                "key": "HADOOP-19000",
                "fields": {
                    "summary": "Title",
                    "description": "A plain {{description}}"
                }
            }
            """.trimIndent()
        )

        assertEquals("A plain {{description}}", response.fields?.description)
    }

    @Test
    fun `can parse a null description`() {
        val response = json.decodeFromString(
            JiraIssueResponse.serializer(),
            """
            {
                "key": "HADOOP-19000",
                "fields": {
                    "summary": "Title",
                    "description": null
                }
            }
            """.trimIndent()
        )

        assertEquals(null, response.fields?.description)
    }

    @Test
    fun `can parse an Atlassian Document Format description as plain text`() {
        val response = json.decodeFromString(
            JiraIssueResponse.serializer(),
            """
            {
                "key": "CLOUD-1",
                "fields": {
                    "summary": "Title",
                    "description": {
                        "type": "doc",
                        "version": 1,
                        "content": [
                            {
                                "type": "paragraph",
                                "content": [
                                    {"type": "text", "text": "First "},
                                    {"type": "text", "text": "paragraph", "marks": [{"type": "strong"}]}
                                ]
                            },
                            {
                                "type": "paragraph",
                                "content": [{"type": "text", "text": "Second paragraph"}]
                            }
                        ]
                    }
                }
            }
            """.trimIndent()
        )

        assertEquals("First paragraph\nSecond paragraph", response.fields?.description)
    }

    @Test
    fun `can parse a comment page`() {
        val response = json.decodeFromString(
            JiraIssueResponse.serializer(),
            """
            {
                "key": "HADOOP-19000",
                "fields": {
                    "summary": "Title",
                    "comment": {
                        "comments": [
                            {
                                "body": "A comment",
                                "created": "2023-12-01T15:29:01.588+0000",
                                "updated": "2023-12-01T15:34:04.177+0000"
                            }
                        ],
                        "maxResults": 1,
                        "total": 1
                    }
                }
            }
            """.trimIndent()
        )

        val comment = response.fields?.comment?.comments?.single()
        assertEquals("A comment", comment?.body)
        assertEquals("2023-12-01T15:34:04.177+0000", comment?.updated)
    }

    /**
     * The shape FINERACT-2315 arrives in: a Markdown report pasted into Jira, then colour-macroed
     * line by line. Jira renders the macros to `<font>` and its escaped asterisks to `<b>{</b>}`.
     *
     * An unbalanced macro Jira could not parse reaches us verbatim, and only the macro itself is
     * removed — the stray `}` stays, because a brace in malformed input is indistinguishable from
     * one the reporter meant to write.
     */
    @Test
    fun `renders a colour-macroed report back to its markdown`() {
        val html = """
            <p><font color="#0000ff"># SMS Campaign Reports API</font></p>

            <p><font color="#0000ff">## Environment</font><br/>
            <font color="#0000ff">- </font><font color="#000000"><b>{</b>}API Endpoint:{<b>}</b></font>
            <font color="#001188"><tt>/api/v1/sms/{id}</tt></font></p>

            <p>{color:#000000}}broken macro</p>
        """.trimIndent()

        assertEquals(
            """
            # SMS Campaign Reports API

            ## Environment

            - API Endpoint:
            `/api/v1/sms/{id}`

            }broken macro
            """.trimIndent(),
            jiraHtmlToText(html)
        )
    }

    @Test
    fun `unescapes entities and fences preformatted blocks`() {
        assertEquals(
            "a < b && c",
            jiraHtmlToText("<p>a &lt; b &amp;&amp; c</p>")
        )
        assertEquals(
            "before\n\n```\nSystem.out.println();\n```\nafter",
            jiraHtmlToText("<p>before</p><pre>System.out.println();</pre><p>after</p>")
        )
    }

    @Test
    fun `reads the rendered copy of a description and its comments`() {
        val response = json.decodeFromString(
            JiraIssueResponse.serializer(),
            """
            {
                "key": "HADOOP-19000",
                "fields": {
                    "summary": "Title",
                    "description": "{color:#ff0000}stored{color}",
                    "comment": {
                        "comments": [
                            {"body": "{color:#ff0000}stored comment{color}",
                             "created": "2023-12-01T15:29:01.588+0000"}
                        ]
                    }
                },
                "renderedFields": {
                    "description": "<p>rendered</p>",
                    "comment": {"comments": [{"body": "<p>rendered comment</p>"}]}
                }
            }
            """.trimIndent()
        )

        assertEquals("<p>rendered</p>", response.renderedFields?.description)
        assertEquals(
            "<p>rendered comment</p>",
            response.renderedFields?.comment?.comments?.single()?.body
        )
        // The stored copy stays available; only its timestamps are still used.
        assertEquals(
            "2023-12-01T15:29:01.588+0000",
            response.fields?.comment?.comments?.single()?.created
        )
    }
}
