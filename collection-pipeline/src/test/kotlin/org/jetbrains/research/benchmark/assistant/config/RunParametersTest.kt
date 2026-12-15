package org.jetbrains.research.benchmark.assistant.config

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RunParameters
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertNull

class RunParametersTest {

    @TempDir
    lateinit var tempDir: Path

    private val defaultRunJson = Path.of("src/main/resources/config/default/run.json").readText()

    @Test
    fun `a config without an input dataset bakes validated tasks only`() = runTest {
        val config = load(defaultRunJson.withoutLine("bake_input_dataset_path"))

        assertNull(config.bakeInputDatasetPath)
    }

    private suspend fun load(json: String): RunParameters {
        tempDir.resolve("run.json").writeText(json)
        return RunParameters.load(tempDir)
    }

    private fun String.withoutLine(key: String) =
        lines().filterNot { it.contains("\"$key\"") }.joinToString("\n").replace(Regex(""",(\s*})"""), "$1")
}
