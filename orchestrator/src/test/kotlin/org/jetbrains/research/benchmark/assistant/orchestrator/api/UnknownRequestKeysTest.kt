package org.jetbrains.research.benchmark.assistant.orchestrator.api

import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.orchestrator.model.request.SavePresetRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.TokenVerifier
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.configureAuth
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.toCallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.ConfigRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.UserRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.service.OrchestratorService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.SharedPoolVisibilityPolicy
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Driven through the preset endpoints with the real service and repository: a name only counts as
 * accepted once its value reads back, and as rejected only if nothing was written.
 */
class UnknownRequestKeysTest {

    private lateinit var configRepo: ConfigRepository
    private lateinit var userRepo: UserRepository

    companion object {
        private const val PRESET_NAME = "my-preset"
        private val SPRING_BOOT = listOf("org.springframework.boot:spring-boot")

        @JvmStatic
        @BeforeAll
        fun setUpDatabase() {
            Database.connect(SingleConnectionDataSource())
        }
    }

    @BeforeEach
    fun setUp() {
        resetDatabase()
        configRepo = ConfigRepository(Dispatchers.IO)
        userRepo = UserRepository(Dispatchers.IO)
    }

    @Test
    fun `the declared dependency lists are stored and read back`() = testApplication {
        configureTestApp()
        val body = presetRequestWithHasDependencyFilter(
            buildJsonObject {
                put("enabled", true)
                put("has_all_dependencies", jsonArrayOf(SPRING_BOOT))
                put("has_at_least_one_dependencies", jsonArrayOf(emptyList()))
            }
        )

        val response = createPreset(body)

        assertEquals(HttpStatusCode.Created, response)
        assertEquals(SPRING_BOOT, storedHasAllDependencies())
    }

    @Test
    fun `a filter parameter the config model does not declare is refused`() = testApplication {
        configureTestApp()
        val body = presetRequestWithHasDependencyFilter(
            buildJsonObject {
                put("enabled", true)
                // Misspelled: the model declares has_all_dependencies.
                put("all_dependencies", jsonArrayOf(SPRING_BOOT))
            }
        )

        val response = httpClient().post("/api/presets") {
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
        val error = Json.parseToJsonElement(response.bodyAsText()).jsonObject["error"]?.jsonPrimitive?.content
        assertTrue(
            error?.contains("all_dependencies") == true,
            "The error should name the offending key, but was: $error",
        )
        // The preset is refused as a whole, not saved with the value lost.
        assertNull(configRepo.findPresetByName(PRESET_NAME, OwnerScope.All))
    }

    @Test
    fun `a filter the config model does not declare is refused`() = testApplication {
        configureTestApp()
        val request = canonicalRequest()
        val repoSearch = request.getValue("repo_search").jsonObject
        val body = JsonObject(
            request + ("repo_search" to JsonObject(repoSearch + ("has_licence_filter" to buildJsonObject {
                put("enabled", true)
            })))
        )

        val response = createPreset(body)

        assertEquals(HttpStatusCode.BadRequest, response)
    }

    @Test
    fun `a filter switched on but not configured is refused`() = testApplication {
        configureTestApp()
        val request = canonicalRequest()
        val repoSearch = request.getValue("repo_search").jsonObject
        val body = JsonObject(
            request + ("repo_search" to JsonObject(repoSearch + ("has_dependency_filter" to buildJsonObject {
                put("enabled", true)
                put("has_all_dependencies", jsonArrayOf(emptyList()))
                put("has_at_least_one_dependencies", jsonArrayOf(emptyList()))
            })))
        )

        val response = httpClient().post("/api/presets") {
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
        val error = Json.parseToJsonElement(response.bodyAsText()).jsonObject["error"]?.jsonPrimitive?.content
        assertTrue(
            error?.contains("has_dependency_filter") == true,
            "The error should name the filter, but was: $error",
        )
        assertNull(configRepo.findPresetByName(PRESET_NAME, OwnerScope.All))
    }

    @Test
    fun `a setting outside the search sections is refused too`() = testApplication {
        configureTestApp()
        val request = canonicalRequest()
        val body = JsonObject(
            request + ("main" to JsonObject(request.getValue("main").jsonObject + ("dataset_pth" to JsonPrimitive("/tmp/x"))))
        )

        val response = createPreset(body)

        assertEquals(HttpStatusCode.BadRequest, response)
        assertNull(configRepo.findPresetByName(PRESET_NAME, OwnerScope.All))
    }

    @Test
    fun `the search sections must not carry the sealed-class discriminator`() = testApplication {
        configureTestApp()
        val request = canonicalRequest()
        val body = JsonObject(
            request + ("repo_search" to JsonObject(request.getValue("repo_search").jsonObject + ("type" to JsonPrimitive("search"))))
        )

        assertEquals(HttpStatusCode.BadRequest, createPreset(body))
    }

    @Test
    fun `a body that is not valid json is answered 400, not 500`() = testApplication {
        configureTestApp()

        val response = httpClient().post("/api/presets") {
            contentType(ContentType.Application.Json)
            setBody("{\"name\": ")
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    private fun canonicalRequest(): JsonObject = apiJson.encodeToJsonElement(
        SavePresetRequest.serializer(),
        testSavePresetRequest(name = PRESET_NAME),
    ).jsonObject

    private fun presetRequestWithHasDependencyFilter(filter: JsonObject): JsonObject {
        val request = canonicalRequest()
        val repoSearch = request.getValue("repo_search").jsonObject
        return JsonObject(
            request + ("repo_search" to JsonObject(repoSearch + ("has_dependency_filter" to filter)))
        )
    }

    private suspend fun ApplicationTestBuilder.createPreset(body: JsonObject): HttpStatusCode =
        httpClient().post("/api/presets") {
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }.status

    private suspend fun ApplicationTestBuilder.storedHasAllDependencies(): List<String> {
        val body = Json.parseToJsonElement(httpClient().get("/api/presets/name/$PRESET_NAME").bodyAsText())
        val filter = body.jsonObject.getValue("repoSearch").jsonObject
            .getValue("has_dependency_filter").jsonObject
        return filter.getValue("has_all_dependencies").jsonArray.map { it.jsonPrimitive.content }
    }

    private fun ApplicationTestBuilder.configureTestApp() {
        val policy = SharedPoolVisibilityPolicy(userRepo, SHARED_OWNER_EMAIL)
        application {
            configurePlugins()
            // Unauthenticated mode: every call is the dev user, which is all the userOnly guard on
            // the preset routes needs. Who may reach them is UserOnlyEndpointsTest's subject.
            configureAuth(
                enabled = false,
                devUserEmail = SHARED_OWNER_EMAIL,
                verifier = TokenVerifier { null },
                resolveUser = { email -> userRepo.findOrCreate(email).toCallerIdentity() },
                resolveScope = { policy.scopeFor(it) },
            )
            configureEndpoints(
                runService = mockk(relaxed = true),
                orchestratorService = OrchestratorService(
                    runRepo = mockk(relaxed = true),
                    batchRepo = mockk(relaxed = true),
                    buildRepo = mockk(relaxed = true),
                    collectionRepo = mockk(relaxed = true),
                    configRepo = configRepo,
                    taskInstanceRepo = mockk(relaxed = true),
                    executionValidationMemoryRepo = mockk(relaxed = true),
                    teamCityClient = mockk(relaxed = true),
                ),
                healthChecker = mockk(),
            )
        }
    }

    private fun ApplicationTestBuilder.httpClient() = createClient { }

    private fun jsonArrayOf(values: List<String>) = buildJsonArray { values.forEach { add(it) } }
}
