package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table

import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.json.jsonb

/**
 * For config sections stored as one JSON document. Every field is written, so a row keeps the values it was saved
 * with when a default changes later (a run config must not change after the fact), and a key the model no longer
 * declares is ignored instead of failing every read of the config.
 */
internal val storedConfigJson = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
}

fun Table.jsonArray(name: String) = jsonType<List<String>>(name)

internal inline fun <reified T : Any> Table.jsonType(name: String, json: Json = Json) = jsonb<T>(
    name = name,
    serialize = { json.encodeToString(it) },
    deserialize = { json.decodeFromString(it) },
)
