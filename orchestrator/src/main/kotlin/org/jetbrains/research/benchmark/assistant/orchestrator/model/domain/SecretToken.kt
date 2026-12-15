package org.jetbrains.research.benchmark.assistant.orchestrator.model.domain

import kotlinx.serialization.Serializable

/**
 * A secret string (e.g. an API token) that masks itself everywhere except at the single
 * point where it is deliberately consumed.
 *
 * The raw value is only reachable via [reveal]; `toString()` — and therefore any string
 * interpolation, structured logging, or error message that captures this object — yields
 * `"****"`. To audit every place the plaintext is read, grep for `.reveal()`.
 *
 * Serializes transparently as its underlying string, so request bodies can send a plain
 * JSON string for each token.
 */
@Serializable
@JvmInline
value class SecretToken(private val value: String) {
    fun reveal(): String = value

    fun isBlank(): Boolean = value.isBlank()

    override fun toString(): String = "****"
}
