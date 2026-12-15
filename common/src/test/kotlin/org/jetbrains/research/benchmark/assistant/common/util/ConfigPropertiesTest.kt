package org.jetbrains.research.benchmark.assistant.common.util

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ConfigPropertiesTest {
    private companion object {
        const val CONFIG_FILE_NAME = "env.sample.properties"
        const val CONFIG_DIRECTORY = "core/src/main/resources/config"
        const val MODULE_DIRECTORY = "collection-pipeline"
    }

    @TempDir
    lateinit var repositoryRoot: File

    private lateinit var moduleDirectory: File

    @BeforeEach
    fun setUp() {
        moduleDirectory = File(repositoryRoot, MODULE_DIRECTORY).apply { mkdirs() }
    }

    @Test
    fun `finds the local config file from the repository root`() {
        val configFile = createConfigFile()

        assertEquals(configFile.canonicalFile, findLocalConfigFile(CONFIG_FILE_NAME, repositoryRoot)?.canonicalFile)
    }

    @Test
    fun `finds the local config file from a module directory`() {
        val configFile = createConfigFile()

        assertEquals(configFile.canonicalFile, findLocalConfigFile(CONFIG_FILE_NAME, moduleDirectory)?.canonicalFile)
    }

    @Test
    fun `returns null when the local config file is absent`() {
        assertNull(findLocalConfigFile(CONFIG_FILE_NAME, repositoryRoot))
        assertNull(findLocalConfigFile(CONFIG_FILE_NAME, moduleDirectory))
    }

    private fun createConfigFile(): File =
        File(repositoryRoot, "$CONFIG_DIRECTORY/$CONFIG_FILE_NAME").apply {
            parentFile.mkdirs()
            writeText("KEY=value")
        }
}
