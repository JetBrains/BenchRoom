package org.jetbrains.research.benchmark.assistant.claudecode

import ai.koog.agents.core.tools.annotations.LLMDescription
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Serializable
private data class TestVerdict(
    @property:LLMDescription("Whether the input should be filtered out")
    val shouldFilterOut: Boolean,
    @property:LLMDescription("A short explanation of the decision")
    val comment: String,
    @property:LLMDescription("Relevant file paths")
    val files: List<String> = emptyList(),
)

class ClaudeJsonSchemaTest {

    private val envelopeJson = Json { ignoreUnknownKeys = true }

    @Test
    fun `schema root is an inlined object, not a ref`() {
        val schema = claudeJsonSchemaFor(TestVerdict.serializer())

        assertEquals("object", schema.typeName())
        assertFalse(schema.containsKey("\$ref"))
    }

    @Test
    fun `schema contains all properties with descriptions`() {
        val schema = claudeJsonSchemaFor(TestVerdict.serializer())

        val properties = schema.getValue("properties").jsonObject
        assertEquals(setOf("shouldFilterOut", "comment", "files"), properties.keys)
        assertEquals(
            "Whether the input should be filtered out",
            properties.getValue("shouldFilterOut").jsonObject.getValue("description").jsonPrimitive.content,
        )
        assertEquals(
            "Relevant file paths",
            properties.getValue("files").jsonObject.getValue("description").jsonPrimitive.content,
        )
    }

    @Test
    fun `required contains only properties without defaults`() {
        val schema = claudeJsonSchemaFor(TestVerdict.serializer())

        val required = schema.getValue("required").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(setOf("shouldFilterOut", "comment"), required.toSet())
    }

    @Test
    fun `structured output from a claude result envelope decodes into the schema's type`() {
        val envelope = """
            {
              "type": "result",
              "subtype": "success",
              "is_error": false,
              "result": "All done",
              "structured_output": {"shouldFilterOut": false, "comment": "uses postgres", "files": ["settings.py"]},
              "num_turns": 7,
              "some_future_field": "ignored"
            }
        """.trimIndent()

        val result = envelopeJson.decodeFromString<ClaudeCodeResult>(envelope)

        val verdict = Json.decodeFromJsonElement<TestVerdict>(result.structuredOutput!!)
        assertEquals(TestVerdict(shouldFilterOut = false, comment = "uses postgres", files = listOf("settings.py")), verdict)
    }

    private fun JsonObject.typeName(): String = when (val type = getValue("type")) {
        is JsonArray -> type.first().jsonPrimitive.content
        else -> type.jsonPrimitive.content
    }
}
