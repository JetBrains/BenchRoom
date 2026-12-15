package org.jetbrains.research.benchmark.assistant.orchestrator.api

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.mockk
import kotlinx.serialization.json.*
import org.jetbrains.research.benchmark.assistant.orchestrator.service.OrchestratorService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.PipelineRunService
import kotlin.test.Test
import kotlin.test.assertEquals

/** Checks that the shipped preset is returned with its expected sections. */
class BuiltInPresetsEndpointTest {

    @Test
    fun `serves the default preset with its expected sections and empty fields`() = testApplication {
        val presets = builtInPresets()

        assertEquals(listOf("default"), presets.keys.toList())
        assertEquals(DEFAULT_LEAVES_EMPTY, emptyPaths(presets.getValue("default")), "default")
    }

    private suspend fun ApplicationTestBuilder.builtInPresets(): Map<String, JsonObject> {
        application {
            configurePlugins()
            configureEndpoints(
                runService = mockk<PipelineRunService>(),
                orchestratorService = mockk<OrchestratorService>(),
                healthChecker = mockk(),
            )
        }
        val response = client.get("/api/presets/built-in")
        assertEquals(HttpStatusCode.OK, response.status)
        return Json.parseToJsonElement(response.bodyAsText()).jsonArray
            .map { it.jsonObject }
            .associateBy { it.getValue("name").jsonPrimitive.content }
    }

    /**
     * The settings left null, empty or blank, nested ones as `docker.image.build_platform` and those of list elements
     * as `docker.mounts[].type`, which counts when any element leaves it empty.
     */
    private fun emptyPaths(element: JsonElement, path: String = ""): Set<String> = when {
        element is JsonNull -> setOf(path)
        element is JsonPrimitive -> if (element.isString && element.content.isBlank()) setOf(path) else emptySet()
        element is JsonObject && element.isEmpty() -> setOf(path)
        element is JsonObject -> element.flatMapTo(sortedSetOf()) { (name, value) ->
            emptyPaths(value, if (path.isEmpty()) name else "$path.$name")
        }
        element is JsonArray && element.isEmpty() -> setOf(path)
        element is JsonArray -> element.flatMapTo(sortedSetOf()) { emptyPaths(it, "$path[]") }
        else -> emptySet()
    }

    private companion object {
        val DEFAULT_LEAVES_EMPTY = sortedSetOf(
            "main.artifacts",
            "main.issue_system.url",
            "repoSearch.contains_file_filter.contains_at_least_one_files",
            "repoSearch.file_content_matches_filter.required_groups",
            "repoSearch.has_dependency_filter.has_all_dependencies",
            "repoSearch.has_dependency_filter.has_at_least_one_dependencies",
            "repoSearch.has_parent_dependency_filter.has_at_least_one_parent_dependencies",
            "repoSearch.star_count_filter.max_stars",
            // A user turning the AI diff filter on picks its model.
            "prSearch.ai_diff_filter.model",
            "prSearch.ai_diff_filter.prompt",
            "prSearch.excluded_directories_filter.directories",
            "commitSearch.ai_diff_filter.model",
            "commitSearch.ai_diff_filter.prompt",
            "commitSearch.excluded_directories_filter.directories",
            "executionValidation.cache_housekeeping.targets",
            "docker.image.build_platform",
            "docker.post_clone_script",
            "docker.env_passthrough",
            "docker.bazel_testlogs",
            "docker.git_credentials",
            "specificRepoIdentifiers",
        )
    }
}
