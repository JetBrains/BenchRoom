package org.jetbrains.research.benchmark.assistant.config

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CommitSearchConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.PRSearchConfig

class SpecificSearchConfigParsingTest {

    @Test
    fun `PRSearchConfig parses specific_prs variant with correct pr numbers`() {
        val json = """{"type": "specific_prs", "pr_numbers": [1, 2, 3]}"""

        val config = Json.decodeFromString<PRSearchConfig>(json)

        val specificPRs = assertIs<PRSearchConfig.SpecificPRs>(config)
        assertEquals(listOf(1, 2, 3), specificPRs.prNumbers)
    }

    @Test
    fun `PRSearchConfig parses specific_prs variant with empty list`() {
        val json = """{"type": "specific_prs", "pr_numbers": []}"""

        val config = Json.decodeFromString<PRSearchConfig>(json)

        val specificPRs = assertIs<PRSearchConfig.SpecificPRs>(config)
        assertEquals(emptyList(), specificPRs.prNumbers)
    }

    @Test
    fun `PRSearchConfig parses search variant`() {
        val json = """{
            "type": "search",
            "complexity_filter": {"enabled": true, "max_files": 10},
            "has_code_file_filter": {"enabled": false, "file_extensions": [".kt"]},
            "has_test_file_filter": {"enabled": false, "file_extensions": [".kt"]},
            "issue_resolving_filter": {"enabled": false},
            "fully_resolves_issue_filter": {"enabled": false},
            "test_updated_apis_filter": {"enabled": false}
        }"""

        val config = Json.decodeFromString<PRSearchConfig>(json)

        val searchConfig = assertIs<PRSearchConfig.Search>(config)
        assertEquals(10, searchConfig.complexityFilter.maxFiles)
        assertEquals(true, searchConfig.complexityFilter.enabled)
    }

    @Test
    fun `CommitSearchConfig parses specific_commits variant with correct hashes`() {
        val json = """{"type": "specific_commits", "commit_hashes": ["abc123", "def456"]}"""

        val config = Json.decodeFromString<CommitSearchConfig>(json)

        val specificCommits = assertIs<CommitSearchConfig.SpecificCommits>(config)
        assertEquals(listOf("abc123", "def456"), specificCommits.commitHashes)
    }

    @Test
    fun `CommitSearchConfig parses specific_commits variant with empty list`() {
        val json = """{"type": "specific_commits", "commit_hashes": []}"""

        val config = Json.decodeFromString<CommitSearchConfig>(json)

        val specificCommits = assertIs<CommitSearchConfig.SpecificCommits>(config)
        assertEquals(emptyList(), specificCommits.commitHashes)
    }

    @Test
    fun `CommitSearchConfig parses search variant`() {
        val json = """{
            "type": "search",
            "complexity_filter": {"enabled": true, "max_files": 30},
            "has_code_file_filter": {"enabled": false, "file_extensions": [".kt"]},
            "has_test_file_filter": {"enabled": false, "file_extensions": [".kt"]},
            "issue_resolving_filter": {"enabled": false},
            "fully_resolves_issue_filter": {"enabled": false},
            "test_updated_apis_filter": {"enabled": false},
            "has_single_parent_filter": {"enabled": false}
        }"""

        val config = Json.decodeFromString<CommitSearchConfig>(json)

        val searchConfig = assertIs<CommitSearchConfig.Search>(config)
        assertEquals(30, searchConfig.complexityFilter.maxFiles)
        assertEquals(true, searchConfig.complexityFilter.enabled)
    }
}
