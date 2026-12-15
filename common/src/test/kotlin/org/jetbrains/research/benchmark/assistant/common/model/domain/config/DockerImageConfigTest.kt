package org.jetbrains.research.benchmark.assistant.common.model.domain.config

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DockerImageConfigTest {
    private fun parse(explanation: String): DockerImageConfig = Json.decodeFromString(
        """{"dockerfile_directory": "d", "docker_image_tag": "t", "agent_explanation": $explanation, "build_platform": null}""",
    )

    @Test
    fun `agent_explanation as a string`() {
        assertEquals("one\ntwo", parse("\"one\\ntwo\"").agentExplanation)
    }

    @Test
    fun `agent_explanation as a list of strings is joined with newlines`() {
        assertEquals("one\ntwo", parse("[\"one\", \"two\"]").agentExplanation)
    }

    @Test
    fun `agent_explanation null`() {
        assertNull(parse("null").agentExplanation)
    }

    @Test
    fun `agent_explanation round trips as a string`() {
        val config = parse("[\"one\", \"two\"]")
        assertEquals(config, Json.decodeFromString<DockerImageConfig>(Json.encodeToString(DockerImageConfig.serializer(), config)))
    }
}
