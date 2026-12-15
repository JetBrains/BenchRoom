package org.jetbrains.research.benchmark.assistant.claudecode

import ai.koog.prompt.structure.json.generator.BasicJsonSchemaGenerator
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Property descriptions are taken from koog's @LLMDescription annotations.
 *
 * Uses the basic generator because it emits a fully inlined schema with a `type: object` root;
 * the standard generator's root-level `$ref` into `$defs` is rejected by the Claude API with
 * `400 input_schema.type: Field required` (verified with CLI 2.1.220).
 */
internal fun <T> claudeJsonSchemaFor(serializer: KSerializer<T>): JsonObject =
    BasicJsonSchemaGenerator.Default
        .generate(
            json = Json.Default,
            name = serializer.descriptor.serialName.substringAfterLast('.'),
            serializer = serializer,
            descriptionOverrides = emptyMap(),
        )
        .schema
