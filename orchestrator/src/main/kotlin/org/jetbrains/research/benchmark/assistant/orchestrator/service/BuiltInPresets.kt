package org.jetbrains.research.benchmark.assistant.orchestrator.service

import kotlinx.serialization.DeserializationStrategy
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import org.jetbrains.research.benchmark.assistant.orchestrator.api.apiJson
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.BuiltInPreset

/**
 * The built-in presets, read from their preset files under `presets/<name>/` in the orchestrator's resources. These
 * started as copies of the pipeline's `config/default`, but are kept apart from it so changes to the pipeline config
 * do not implicitly change what the website offers. As in the pipeline, a section file the preset's directory lacks
 * comes from `default/`. The files are
 * decoded as an upload of them through `scripts/upload-preset.main.kts` would be.
 */
object BuiltInPresets {

    private class Source(val name: String, val description: String)

    private val sources = listOf(
        Source(name = "default", description = "The default settings, all of them editable"),
    )

    val all: List<BuiltInPreset> by lazy { sources.map(::load) }

    private fun load(source: Source) = BuiltInPreset(
        name = source.name,
        description = source.description,
        main = source.section("main.json", MainConfig.serializer()),
        commitSearch = source.section("commitsearch.json", CommitSearchConfig.Search.serializer()),
        prSearch = source.section("prsearch.json", PRSearchConfig.Search.serializer()),
        repoSearch = source.section("reposearch.json", RepoSearchConfig.Search.serializer()),
        taskGeneration = source.section("taskgeneration.json", TaskGenerationConfig.serializer()),
        executionValidation = source.section("executionvalidation.json", ExecutionValidationConfig.serializer()),
        docker = source.section("docker.json", DockerConfig.serializer()),
        specificRepoIdentifiers = source.section("run.json", RunParameters.serializer()).specificRepoIdentifiers,
    )

    private fun <T> Source.section(fileName: String, deserializer: DeserializationStrategy<T>): T {
        val file = BuiltInPresets::class.java.getResource("/presets/$name/$fileName")
            ?: BuiltInPresets::class.java.getResource("/presets/default/$fileName")
            ?: error("No $fileName for the built-in preset $name in presets/$name or presets/default")
        return apiJson.decodeFromString(deserializer, file.readText())
    }
}
