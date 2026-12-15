package org.jetbrains.research.benchmark.assistant.common.util

import java.util.Base64

/**
 * Custom header carrying the same `Basic ...` value as `Authorization` header.
 *
 * Needed because a reverse proxy that validates basic auth may strip the `Authorization` header,
 * so the backend would never see the credentials it must independently verify. Clients send both
 * headers: `Authorization` satisfies the proxy, this one reaches the backend.
 */
const val BASIC_AUTH_HEADER = "X-Basic-Authorization"

/** Builds the value for an `Authorization` header carrying HTTP Basic credentials. */
fun basicAuthHeaderValue(username: String, password: String): String =
    "Basic " + Base64.getEncoder().encodeToString("$username:$password".toByteArray())

/**
 * Extracts (username, password) from an `Authorization: Basic ...` header value,
 * or null when the header is not Basic auth or the payload is malformed.
 */
fun decodeBasicAuthCredentials(authorizationHeader: String): Pair<String, String>? {
    if (!authorizationHeader.startsWith("Basic ")) return null
    val decoded = try {
        Base64.getDecoder().decode(authorizationHeader.removePrefix("Basic ")).toString(Charsets.UTF_8)
    } catch (_: IllegalArgumentException) {
        return null
    }
    val colon = decoded.indexOf(':')
    if (colon < 0) return null
    return decoded.substring(0, colon) to decoded.substring(colon + 1)
}
