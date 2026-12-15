package org.jetbrains.research.benchmark.assistant.util

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class GarServiceAccountCredentialsTest {
    private val values = mapOf(
        "GAR_SA_PROJECT_ID" to "project",
        "GAR_SA_PRIVATE_KEY_ID" to "key-id",
        "GAR_SA_PRIVATE_KEY" to "-----BEGIN PRIVATE KEY-----\ntest-key\n-----END PRIVATE KEY-----\n",
        "GAR_SA_CLIENT_EMAIL" to "service@project.iam.gserviceaccount.com",
        "GAR_SA_CLIENT_ID" to "client-id",
    )

    @Test
    fun `absent service account enables helper fallback`() {
        assertNull(getGarServiceAccountCredentialsOrNull({ null }, Properties()))
        assertNull(getGarServiceAccountCredentialsOrNull({ " " }, Properties()))
    }

    @Test
    fun `complete TeamCity environment still produces service account JSON`() {
        val credentials = getGarServiceAccountCredentialsOrNull(values::get, Properties())!!
        assertEquals("_json_key", credentials.username)
        val json = Json.parseToJsonElement(credentials.password).jsonObject
        assertEquals("service_account", json.getValue("type").jsonPrimitive.content)
        for ((key, field) in mapOf(
            "GAR_SA_PROJECT_ID" to "project_id", "GAR_SA_PRIVATE_KEY_ID" to "private_key_id",
            "GAR_SA_PRIVATE_KEY" to "private_key", "GAR_SA_CLIENT_EMAIL" to "client_email", "GAR_SA_CLIENT_ID" to "client_id",
        )) assertEquals(values.getValue(key), json.getValue(field).jsonPrimitive.content)
    }

    @Test
    fun `secret properties remain supported and environment wins`() {
        val properties = Properties().apply { putAll(this@GarServiceAccountCredentialsTest.values) }
        val credentials = getGarServiceAccountCredentialsOrNull({ if (it == "GAR_SA_PROJECT_ID") "env-project" else null }, properties)!!
        val json = Json.parseToJsonElement(credentials.password).jsonObject
        assertEquals("env-project", json.getValue("project_id").jsonPrimitive.content)
        assertEquals(values.getValue("GAR_SA_CLIENT_ID"), json.getValue("client_id").jsonPrimitive.content)
    }

    @Test
    fun `partial service account fails instead of silently switching accounts`() {
        for (missing in values.keys) {
            val error = assertFailsWith<IllegalArgumentException> {
                getGarServiceAccountCredentialsOrNull((values - missing)::get, Properties())
            }
            assertEquals("$missing in env.secret.properties", error.message)
        }
    }
}
