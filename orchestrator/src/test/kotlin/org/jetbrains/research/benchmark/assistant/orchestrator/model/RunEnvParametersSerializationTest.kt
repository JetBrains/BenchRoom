package org.jetbrains.research.benchmark.assistant.orchestrator.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunEnvParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken

/**
 * Verifies the JSON contract for [RunEnvParameters] — the part exercised when a request body is
 * deserialized. The service-level unit tests use a mocked TeamCity client and never round-trip
 * the request through kotlinx-serialization, so this is where the value-class token and optional-field
 * defaults are actually checked.
 */
class RunEnvParametersSerializationTest {

    // Mirrors the server's kotlinx-json config (see api/Plugins.kt).
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `full env parameters round-trip through JSON`() {
        val original = RunEnvParameters(
            githubToken = SecretToken("gh-tok"),
            litellmToken = SecretToken("ll-tok"),
            litellmBaseUrl = "https://litellm.test/",
            youtrackToken = SecretToken("yt-tok"),
        )

        val decoded = json.decodeFromString<RunEnvParameters>(json.encodeToString(original))

        assertEquals("gh-tok", decoded.githubToken.reveal())
        assertEquals("ll-tok", decoded.litellmToken.reveal())
        assertEquals("https://litellm.test/", decoded.litellmBaseUrl)
        assertEquals("yt-tok", decoded.youtrackToken.reveal())
    }

    @Test
    fun `tokens serialize as plain strings`() {
        val encoded = json.parseToJsonElement(
            json.encodeToString(
                RunEnvParameters(
                    githubToken = SecretToken("gh-tok"),
                    litellmToken = SecretToken("ll-tok"),
                )
            )
        ).jsonObject

        // A @JvmInline value class must serialize transparently as its wrapped string.
        assertEquals("gh-tok", encoded["githubToken"]?.jsonPrimitive?.content)
        assertEquals("ll-tok", encoded["litellmToken"]?.jsonPrimitive?.content)
    }

    @Test
    fun `omitted optional fields fall back to defaults`() {
        // Fields are optional; per-run configuration can fill them from the environment.
        val decoded = json.decodeFromString<RunEnvParameters>("""{ "litellmToken": "ll-tok" }""")

        assertEquals("ll-tok", decoded.litellmToken.reveal())
        assertTrue(decoded.githubToken.isBlank())
        assertEquals("", decoded.litellmBaseUrl)
        assertTrue(decoded.youtrackToken.isBlank())
    }

    @Test
    fun `SecretToken masks its value in toString but reveals the raw value`() {
        val token = SecretToken("super-secret")

        assertEquals("****", token.toString())
        assertFalse(token.toString().contains("super-secret"))
        assertEquals("super-secret", token.reveal())
    }
}
