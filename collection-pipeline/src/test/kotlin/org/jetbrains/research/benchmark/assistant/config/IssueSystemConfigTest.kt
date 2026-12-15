package org.jetbrains.research.benchmark.assistant.config

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DEFAULT_JIRA_URL
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.IssueSystem
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.IssueSystemId
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.MainConfig
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalSerializationApi::class)
class IssueSystemConfigTest {

    private val json = Json { decodeEnumsCaseInsensitive = true }

    @Test
    fun `reads the flat form every config on disk is written in`() {
        assertEquals(
            IssueSystem(IssueSystemId.YOUTRACK),
            json.decodeFromString(IssueSystem.serializer(), "\"youtrack\"")
        )
    }

    @Test
    fun `reads the nested form`() {
        assertEquals(
            IssueSystem(IssueSystemId.JIRA, "https://jira.example.com/"),
            json.decodeFromString(
                IssueSystem.serializer(),
                """{"provider": "jira", "url": "https://jira.example.com/"}"""
            )
        )
    }

    @Test
    fun `writes the nested form`() {
        assertEquals(
            """{"provider":"JIRA","url":"https://jira.example.com/"}""",
            json.encodeToString(IssueSystem.serializer(), IssueSystem(IssueSystemId.JIRA, "https://jira.example.com/"))
        )
    }

    @Test
    fun `falls back to the default url when none is given or it is blank`() {
        assertEquals(DEFAULT_JIRA_URL, IssueSystem(IssueSystemId.JIRA).jiraUrl)
        assertEquals(DEFAULT_JIRA_URL, IssueSystem(IssueSystemId.JIRA, "").jiraUrl)
        assertEquals(DEFAULT_JIRA_URL, IssueSystem(IssueSystemId.JIRA, "   ").jiraUrl)
        assertEquals("https://jira.example.com/", IssueSystem(IssueSystemId.JIRA, "https://jira.example.com/").jiraUrl)
    }

    /**
     * The nested form is a breaking change to a file format that ships in this repo, so this loads
     * every `main.json` as it stands rather than a copy of one.
     */
    @Test
    fun `every main config shipped in this module still loads`() = runTest {
        val configRoot = Path.of("src/main/resources/config")
        assertTrue(configRoot.isDirectory(), "no config root at ${configRoot.toAbsolutePath()}")

        val dirs = Files.list(configRoot).use { paths ->
            paths.filter { it.resolve("main.json").exists() }.toList()
        }
        assertTrue(dirs.size >= 6, "expected the shipped configs, found ${dirs.map { it.name }}")

        dirs.forEach { dir ->
            val main = MainConfig.load(dir)
            assertTrue(
                main.issueSystem.provider in IssueSystemId.entries,
                "${dir.name}/main.json did not yield a provider"
            )
            assertTrue(main.issueSystem.jiraUrl.isNotBlank(), "${dir.name}/main.json yielded a blank Jira url")
        }
    }
}
