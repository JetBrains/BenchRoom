package org.jetbrains.research.benchmark.assistant.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConfigsUtilsTest {

    @Test
    fun `loadEnv reads the properties bundled in resources`() {
        val properties = loadEnv("env.secret.example.properties")

        assertEquals("<your-llm-api-key>", properties.getProperty("LITELLM_API_KEY"))
    }

    // The optional secret file can be absent when values are supplied through environment variables.
    @Test
    fun `loadEnv treats a missing secret file as having no fallbacks`() {
        val properties = loadEnv("env.absent.properties")

        assertTrue(properties.isEmpty)
    }
}
