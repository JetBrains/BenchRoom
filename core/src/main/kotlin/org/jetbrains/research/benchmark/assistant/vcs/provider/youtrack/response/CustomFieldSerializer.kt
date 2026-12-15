package org.jetbrains.research.benchmark.assistant.vcs.provider.youtrack.response

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal object CustomFieldSerializer : KSerializer<YouTrackIssueResponse.CustomField> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("CustomField") {
        element<String>("name")
        element<String>("value", isOptional = true)
    }

    override fun serialize(encoder: Encoder, value: YouTrackIssueResponse.CustomField) {
        throw NotImplementedError("Serialization is not supported for CustomField")
    }

    override fun deserialize(decoder: Decoder): YouTrackIssueResponse.CustomField {
        val jsonDecoder = decoder as JsonDecoder
        val element = jsonDecoder.decodeJsonElement().jsonObject

        val name = element["name"]?.jsonPrimitive?.content ?: ""
        val valueElement = element["value"]

        val extractedValue = extractValue(valueElement)

        return YouTrackIssueResponse.CustomField(name = name, value = extractedValue)
    }

    private fun extractValue(valueElement: JsonElement?): String? {
        if (valueElement == null || valueElement !is JsonObject) return null


        // Handle single value object: {"name": "Task"}
        return valueElement["name"]?.jsonPrimitive?.content
    }
}
