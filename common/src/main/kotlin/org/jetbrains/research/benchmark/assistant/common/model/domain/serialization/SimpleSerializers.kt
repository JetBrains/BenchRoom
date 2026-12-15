package org.jetbrains.research.benchmark.assistant.common.model.domain.serialization

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/**
 * A custom serializer for handling the serialization and deserialization of integers as strings.
 *
 * This serializer encodes an integer as its string representation during the serialization process
 * and decodes a string back into an integer during the deserialization process.
 *
 * It implements the [KSerializer] interface for the [Int] data type, and modifies the encoding
 * format to store integers as strings. This can be useful in scenarios where strict string-based
 * representations of integers are required, such as interoperating with systems or APIs that
 * expect integers in a textual format.
 *
 * The serialized representation of the integer is defined as a `STRING` primitive kind
 * in the corresponding descriptor.
 */
internal object IntAsStringSerializer : KSerializer<Int> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("IntAsString", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Int) {
        encoder.encodeString(value.toString())
    }

    override fun deserialize(decoder: Decoder): Int {
        return decoder.decodeString().toInt()
    }
}


/**
 * A custom serializer for handling a list of strings as a single string, where the list is represented in
 * JSON format during serialization and deserialization processes. This serializer bridges the gap
 * between a compact stringified representation of a list in JSON and a Kotlin `List<String>` object.
 *
 * The serialization and deserialization processes are implemented using the kotlinx.serialization library.
 * It ensures the data remains consistent, simple, and human-readable while conforming to the JSON structure.
 *
 * The serialized representation includes added spacing between elements for enhanced readability,
 * which differentiates it from default JSON serialization.
 *
 * This object is useful in scenarios where lists need to be transmitted or stored as compact, readable strings
 * while maintaining their JSON structure.
 */
internal object StringifiedStringListSerializer : KSerializer<List<String>> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("StringifiedList", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): List<String> {
        val jsonString = decoder.decodeString()
        return Json.decodeFromString(JsonArray.serializer(), jsonString).map {
            it.jsonPrimitive.content
        }
    }

    override fun serialize(encoder: Encoder, value: List<String>) {
        val json = Json.encodeToString(JsonArray(value.map { JsonPrimitive(it) }))
        val withSpaces = json.replace("\",\"", "\", \"")
        encoder.encodeString(withSpaces)
    }
}

// The format that we are serializing here is almost ISO-8601, but with a different format for the time part.
// ISO-8601 is as follows: "2023-03-10T03:16:46Z"
// But we have "2023-03-10 03:16:46+00:00"
// The difference is in the "T" in the middle and the time zone notation. Some things are handled by Instant.parse
// and some are not, and have to be manually formatted correctly to be consistent.
// This seems to be unique to the SWE-Java dataset, and maybe we should add a different serializer for the others.
internal object AlmostISO8601Serializer : KSerializer<Instant> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("AlmostISO8601", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Instant) {
        val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ssxxx")
        val formatted = value
            .toJavaInstant()
            .atOffset(ZoneOffset.UTC)
            .format(formatter)

        encoder.encodeString(formatted)
    }

    override fun deserialize(decoder: Decoder): Instant {
        return Instant.parse(decoder.decodeString().replace(" ", "T"))
    }
}

fun Encoder.asJsonEncoder() = this as? JsonEncoder ?: error("This serializer can be used only with Json format.")
fun Decoder.asJsonDecoder() = this as? JsonDecoder ?: error("This serializer can be used only with Json format.")
