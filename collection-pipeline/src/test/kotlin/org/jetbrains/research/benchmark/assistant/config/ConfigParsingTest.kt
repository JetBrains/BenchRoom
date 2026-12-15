package org.jetbrains.research.benchmark.assistant.config

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import org.jetbrains.research.benchmark.assistant.orchestrator.client.OrchestratorHttpClient
import kotlin.time.Instant
import java.io.File
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ConfigParsingTest {


    @Test
    fun `all configurations in config directory can be parsed`() = runBlocking {
        val configDir = File("src/main/resources/config")
        val configDirectories = configDir.listFiles()
            ?.filter { it.isDirectory }
            ?: error("Config directory not found or empty: ${configDir.absolutePath}")

        configDirectories.forEach { directory ->
            try {
                val loader = LocalConfigLoader(directory.toPath())
                loader.loadSearch()
                loader.loadValidation()
            } catch (e: Exception) {
                throw AssertionError("Expected files in ${directory.name} to be parseable", e)
            }
        }
    }


    @Test
    fun `presets without the new blocks keep cache housekeeping and the directory filter off`() = runBlocking {
        for (preset in listOf("default")) {
            val loader = LocalConfigLoader(Path.of("src/main/resources/config/$preset"))
            assertFalse(loader.loadValidation().executionValidation.cacheHousekeeping.enabled, preset)
            // Read unnarrowed: a preset with specific commits runs no filters at all
            val commitSearch = CommitSearchConfig.load(Path.of("src/main/resources/config/$preset"))
            assertFalse(commitSearch.excludedDirectoriesFilter.enabled, preset)
        }
    }

    @Test
    fun `run json supplies the values main and executionvalidation no longer carry`() = runBlocking {
        val loader = LocalConfigLoader(Path.of("src/main/resources/config/openai"))

        val common = loader.loadCommon()
        val search = loader.loadSearch()
        val validation = loader.loadValidation()
        assertEquals(10000, search.params.maxTasksToFind)
        assertEquals(10000, validation.params.maxTasksToValidate)
        assertEquals("dataset/dataset.json", common.params.datasetPath)
        assertEquals(common.params, search.params)
        assertEquals(common.params, validation.params)
    }

    @Test
    fun `targets in run json replace the section's filters with the specific variant`() = runBlocking {
        val search = LocalConfigLoader(Path.of("src/main/resources/config/dubbo")).loadSearch()

        val repos = assertIs<RepoSearchConfig.SpecificRepositories>(search.repoSearch)
        assertEquals(listOf("apache/dubbo", "apache/druid"), repos.repositories.map { "${it.owner}/${it.name}" })
    }

    @Test
    fun `a directory without targets keeps its filters`(): Unit = runBlocking {
        val search = LocalConfigLoader(Path.of("src/main/resources/config/default")).loadSearch()

        assertIs<RepoSearchConfig.Search>(search.repoSearch)
        assertIs<PRSearchConfig.Search>(search.prSearch)
    }
    @Test
    fun `all remote variants round trip with separate run parameters and preserve stage boundaries`(): Unit = runBlocking {
        val dir = Path.of("src/main/resources/config/default")
        val local = LocalConfigLoader(dir)
        val search = local.loadSearch()
        val validation = local.loadValidation()
        val docker = DockerConfig.load(dir)
        val params = search.params.copy(
            datasetPath = "custom/dataset",
            maxTasksToFind = 42,
            maxTasksToValidate = 17,
        )
        val timestamp = Instant.parse("2026-01-01T00:00:00Z")
        val configs: List<RunConfig> = listOf(
            SearchRunConfig(
                id = "search", name = "test", description = null,
                main = search.main, params = params,
                commitSearch = search.commitSearch, prSearch = search.prSearch,
                repoSearch = search.repoSearch, taskGeneration = search.taskGeneration,
                createdAt = timestamp, updatedAt = timestamp,
            ),
            ValidationRunConfig(
                id = "validation", name = "test", description = null,
                main = validation.main, params = params,
                executionValidation = validation.executionValidation, docker = docker,
                createdAt = timestamp, updatedAt = timestamp,
            ),
            SearchValidateRunConfig(
                id = "both", name = "test", description = null,
                main = search.main, params = params,
                commitSearch = search.commitSearch, prSearch = search.prSearch,
                repoSearch = search.repoSearch, taskGeneration = search.taskGeneration,
                executionValidation = validation.executionValidation, docker = docker,
                createdAt = timestamp, updatedAt = timestamp,
            ),
        )
        val json = Json { encodeDefaults = true }
        for (config in configs) {
            val encoded = json.encodeToString<RunConfig>(config)
            val sections = json.parseToJsonElement(encoded).jsonObject
            val main = sections.getValue("main").jsonObject
            assertFalse("dataset_path" in main)
            assertFalse("max_tasks_to_find" in main)
            assertFalse("max_tasks_to_validate" in main)
            assertEquals(
                json.encodeToJsonElement(RunParameters.serializer(), params),
                sections.getValue("params"),
            )
            val decoded = json.decodeFromString<RunConfig>(encoded)
            assertEquals(config, decoded)
            val client = mockk<OrchestratorHttpClient>()
            coEvery { client.getConfig(config.id) } returns decoded
            val remote = RemoteConfigLoader(config.id, client)
            assertEquals(CommonConfig(config.main, params), remote.loadCommon())
            if (config is SearchConfigSections) {
                val loaded = remote.loadSearch()
                assertEquals(params, loaded.params)
                assertEquals(config.repoSearch, loaded.repoSearch)
            } else {
                assertFailsWith<IllegalStateException> { remote.loadSearch() }
            }
            if (config is ValidationConfigSections) {
                val loaded = remote.loadValidation()
                assertEquals(params, loaded.params)
                assertEquals(config.executionValidation, loaded.executionValidation)
            } else {
                assertFailsWith<IllegalStateException> { remote.loadValidation() }
            }
        }
    }

}
