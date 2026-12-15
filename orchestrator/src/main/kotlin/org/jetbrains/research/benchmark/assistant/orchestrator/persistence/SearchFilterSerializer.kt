package org.jetbrains.research.benchmark.assistant.orchestrator.persistence

import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.serializer

object SearchFilterSerializer {

    // encodeDefaults: every declared field is written even when it equals its default value, so
    //   toNamedFilters (which requires each field present) and callers get the complete key set.
    // ignoreUnknownKeys: tolerate stored keys the config model doesn't declare — e.g. filters saved
    //   with a client-side field name (has_dependency_filter's `dependencies`, which the model never
    //   had). Stays lenient where the API's Json is strict: it reads rows written by older versions.
    @PublishedApi
    internal val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    inline fun <reified T> toNamedFilters(search: T, prefix: String? = null): Map<String, String> {
        val searchSerializer = serializer<T>()
        val encoded = json.encodeToJsonElement(searchSerializer, search).jsonObject
        return (0 until searchSerializer.descriptor.elementsCount).mapNotNull { i ->
            val name = searchSerializer.descriptor.getElementName(i)
            val filterJson = encoded[name]!!
            val key = if (prefix != null) "$prefix.$name" else name
            key to filterJson.toString()
        }.toMap()
    }

    // Absent keys are skipped rather than force-unwrapped, so filters recorded before a newer field
    // existed still deserialize — the missing field falls back to its default in the target type.
    inline fun <reified T> fromNamedFilters(prefix: String, filters: Map<String, String?>): T {
        val descriptor = serializer<T>().descriptor
        val jsonObject = JsonObject(
            descriptor.elementNames.mapNotNull { name ->
                filters["$prefix.$name"]?.let { name to json.parseToJsonElement(it) }
            }.toMap()
        )
        return json.decodeFromJsonElement(jsonObject)
    }
}
