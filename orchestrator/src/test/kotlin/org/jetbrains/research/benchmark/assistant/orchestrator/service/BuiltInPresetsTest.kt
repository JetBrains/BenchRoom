package org.jetbrains.research.benchmark.assistant.orchestrator.service

import kotlinx.serialization.DeserializationStrategy
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import org.jetbrains.research.benchmark.assistant.orchestrator.api.apiJson
import kotlin.test.Test
import kotlin.test.assertEquals

class BuiltInPresetsTest {

    private val default get() = BuiltInPresets.all.single { it.name == "default" }
    @Test
    fun `the only built-in preset is default`() {
        assertEquals(listOf("default"), BuiltInPresets.all.map { it.name })
    }

    @Test
    fun `default takes its sections from the default files`() {
        assertEquals(defaultFile("main.json", MainConfig.serializer()), default.main)
        assertEquals(defaultFile("commitsearch.json", CommitSearchConfig.Search.serializer()), default.commitSearch)
        assertEquals(defaultFile("prsearch.json", PRSearchConfig.Search.serializer()), default.prSearch)
        assertEquals(defaultFile("reposearch.json", RepoSearchConfig.Search.serializer()), default.repoSearch)
        assertEquals(defaultFile("taskgeneration.json", TaskGenerationConfig.serializer()), default.taskGeneration)
        assertEquals(defaultFile("executionvalidation.json", ExecutionValidationConfig.serializer()), default.executionValidation)
        assertEquals(defaultFile("docker.json", DockerConfig.serializer()), default.docker)
    }

    @Test
    fun `a search from default looks in no particular repositories`() {
        assertEquals(emptyList(), default.specificRepoIdentifiers)
    }


    private fun <T> defaultFile(fileName: String, deserializer: DeserializationStrategy<T>): T =
        apiJson.decodeFromString(deserializer, checkNotNull(javaClass.getResource("/presets/default/$fileName")).readText())
}
