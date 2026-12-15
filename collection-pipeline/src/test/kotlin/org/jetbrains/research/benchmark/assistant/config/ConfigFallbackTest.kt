package org.jetbrains.research.benchmark.assistant.config

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ConfigFallbackTest {

    companion object {
        const val MALFORMED_CONFIG_JSON = """{"value": "missing-closing-brace", "number": 2"""

        const val GITHUB_DIR = "config/github"
        const val DEFAULT_DIR = "config/default"
        const val TEST_FILENAME = "test.json"
        private const val NONEXISTENT_ENV_VAR = "NONEXISTENT_ENV_VAR"

    }
    private val config1 = TestConfig("value1", 1)
    private val config2 = TestConfig("value2", 2)

    private fun Path.writeTempConfigFile(configDir: String, filename: String, config: TestConfig): Path {
        val dir = this.resolve(configDir).createDirectories()
        val file = dir.resolve(filename)
        file.writeText(Json.Default.encodeToString(config))
        return file
    }

    private fun Path.writeTempConfigFile(configDir: String, filename: String, content: String): Path {
        val dir = this.resolve(configDir).createDirectories()
        val file = dir.resolve(filename)
        file.writeText(content)
        return file
    }

    private fun Path.writeStringToSpecifiedConfigFile(content: String): Path =
        this.writeTempConfigFile(GITHUB_DIR, TEST_FILENAME, content)

    private fun Path.writeSpecifiedConfigFile(config: TestConfig): Path =
        this.writeTempConfigFile(GITHUB_DIR, TEST_FILENAME, config)

    private fun Path.writeDefaultConfigFile(config: TestConfig): Path =
        this.writeTempConfigFile(DEFAULT_DIR, TEST_FILENAME, config)

    private fun Path.getSpecifiedConfigPath(): Path =
        this.resolve(GITHUB_DIR).resolve(TEST_FILENAME)

    @Test
    fun `loadConfig loads from specified config dir when env not set`(@TempDir tempDir: Path) = runTest {
        val specifiedFile = tempDir.writeSpecifiedConfigFile(config1)
        tempDir.writeDefaultConfigFile(config2)

        val result = loadConfig<TestConfig>(
            envVarName = NONEXISTENT_ENV_VAR,
            configPath = specifiedFile,
            json = Json.Default
        )

        assertEquals(config1, result)
    }

    @Test
    fun `loadConfig falls back to default config dir when specified not found`(@TempDir tempDir: Path) = runTest {
        val specifiedFile = tempDir.getSpecifiedConfigPath()
        tempDir.writeDefaultConfigFile(config2)

        val result = loadConfig<TestConfig>(
            envVarName = NONEXISTENT_ENV_VAR,
            configPath = specifiedFile,
            json = Json.Default
        )

        assertEquals(config2, result)
    }

    @Test
    fun `loadConfig throws when no config found in any location`(@TempDir tempDir: Path) = runTest {
        val specifiedFile = tempDir.getSpecifiedConfigPath()

        assertFailsWith<IllegalArgumentException> {
            loadConfig<TestConfig>(
                envVarName = NONEXISTENT_ENV_VAR,
                configPath = specifiedFile,
                json = Json.Default
            )
        }
    }

    @Test
    fun `loadConfig throws on malformed JSON in specified file`(@TempDir tempDir: Path) = runTest {
        val specifiedFile = tempDir.writeStringToSpecifiedConfigFile(MALFORMED_CONFIG_JSON)

        assertFailsWith<IllegalArgumentException> {
            loadConfig<TestConfig>(
                envVarName = NONEXISTENT_ENV_VAR,
                configPath = specifiedFile,
                json = Json.Default
            )
        }
    }

    @Test
    fun `loadConfig loads from environment variable when set`(@TempDir tempDir: Path) = runTest {
        val envVarName = "TEST_ENV_VAR"
        val envConfig = TestConfig("env_value", 99)
        val envProvider = MapEnvProvider(mapOf(envVarName to Json.Default.encodeToString(envConfig)))

        tempDir.writeSpecifiedConfigFile(config1)
        tempDir.writeDefaultConfigFile(config2)

        val result = loadConfig<TestConfig>(
            envVarName = envVarName,
            configPath = tempDir.getSpecifiedConfigPath(),
            json = Json.Default,
            envProvider = envProvider
        )

        assertEquals(envConfig, result)
    }

    @Serializable
    private data class TestConfig(
        val value: String,
        val number: Int
    )

    private class MapEnvProvider(private val env: Map<String, String>) : EnvProvider {
        override fun getEnv(name: String): String? = env[name]
    }
}