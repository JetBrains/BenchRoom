package org.jetbrains.research.benchmark.assistant.vcs.provider.jira.response

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Reads a Jira text field as plain text. REST API v2 answers with a wiki-markup string, but Jira
 * Cloud instances can send an Atlassian Document Format object for the very same field, which would
 * otherwise fail to deserialize. ADF is flattened by concatenating its text nodes.
 */
internal object JiraTextSerializer : KSerializer<String> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("JiraText", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: String) {
        throw NotImplementedError("Serialization is not supported for Jira text fields")
    }

    override fun deserialize(decoder: Decoder): String {
        val element = (decoder as JsonDecoder).decodeJsonElement()
        if (element is JsonPrimitive) return element.contentOrNull ?: ""
        return flattenAdf(element).trim()
    }

    private fun flattenAdf(element: JsonElement): String = when (element) {
        is JsonPrimitive -> element.contentOrNull ?: ""
        is JsonArray -> element.joinToString("") { flattenAdf(it) }
        is JsonObject -> {
            val ownText = element["text"]?.jsonPrimitive?.contentOrNull ?: ""
            val childText = element["content"]?.let { flattenAdf(it) } ?: ""
            // Block nodes (paragraphs, headings, list items) hold their text in `content`; breaking
            // after each one keeps the flattened text readable. The `doc` root needs no trailing break.
            val isBlock = childText.isNotEmpty() && element["type"]?.jsonPrimitive?.contentOrNull != "doc"
            ownText + childText + if (isBlock) "\n" else ""
        }
    }
}
