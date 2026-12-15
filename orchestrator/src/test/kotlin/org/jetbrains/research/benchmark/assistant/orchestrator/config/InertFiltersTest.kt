package org.jetbrains.research.benchmark.assistant.orchestrator.config

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.AIDiffFilterConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CodeChangeType
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.RepoSearchConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.inertFilters
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Mirrors `filterConfigError` in `frontend/src/lib/config.ts`; the two rules have to agree. */
class InertFiltersTest {

    private val request = testSavePresetRequest()

    private fun inertOf(repoSearch: RepoSearchConfig.Search) =
        inertFilters(request.main, repoSearch, request.commitSearch, request.prSearch)

    @Test
    fun `the shipped default config has no inert filter`() {
        assertEquals(
            emptyList(),
            inertFilters(request.main, request.repoSearch, request.commitSearch, request.prSearch),
        )
    }

    @Test
    fun `an AI diff filter without a question or a model is inert`() {
        val inert = inertFilters(
            request.main.copy(codeChangeType = CodeChangeType.PR),
            request.repoSearch,
            request.commitSearch,
            request.prSearch.copy(aiDiffFilter = AIDiffFilterConfig(enabled = true, prompt = " ", model = "")),
        )

        assertEquals(
            listOf("pr_search.ai_diff_filter.prompt is blank", "pr_search.ai_diff_filter.model is blank"),
            inert,
        )
    }

    @Test
    fun `a filter with no dependency named is inert`() {
        val inert = inertOf(
            request.repoSearch.copy(
                hasDependencyFilter = request.repoSearch.hasDependencyFilter.copy(
                    enabled = true, hasAllDependencies = emptyList(), hasAtLeastOneDependencies = emptyList(),
                )
            )
        )

        assertTrue(inert.any { it.contains("has_dependency_filter") }, "was: $inert")
    }

    @Test
    fun `a blank entry does not count as naming a dependency`() {
        val inert = inertOf(
            request.repoSearch.copy(
                hasDependencyFilter = request.repoSearch.hasDependencyFilter.copy(
                    enabled = true, hasAllDependencies = listOf("  "), hasAtLeastOneDependencies = emptyList(),
                )
            )
        )

        assertTrue(inert.any { it.contains("has_dependency_filter") }, "was: $inert")
    }

    // Groups are ANDed, so one empty group rejects everything however many others are filled.
    @Test
    fun `an empty group beside a filled one is rejected`() {
        val inert = inertOf(
            request.repoSearch.copy(
                fileContentMatchesFilter = request.repoSearch.fileContentMatchesFilter.copy(
                    enabled = true,
                    filePathSuffixes = listOf("build.gradle.kts"),
                    requiredGroups = listOf(emptyList(), listOf("spring-boot")),
                )
            )
        )

        assertTrue(inert.any { it.contains("empty group") }, "was: $inert")
    }

    @Test
    fun `groups that all carry a pattern are accepted`() {
        val inert = inertOf(
            request.repoSearch.copy(
                fileContentMatchesFilter = request.repoSearch.fileContentMatchesFilter.copy(
                    enabled = true,
                    filePathSuffixes = listOf("build.gradle.kts"),
                    requiredGroups = listOf(listOf("io\\.ktor"), listOf("postgresql")),
                )
            )
        )

        assertEquals(emptyList(), inert)
    }

    @Test
    fun `a star count window with no floor and no ceiling is inert`() {
        val inert = inertOf(
            request.repoSearch.copy(
                starCountFilter = request.repoSearch.starCountFilter.copy(enabled = true, minStars = 0, maxStars = null)
            )
        )

        assertTrue(inert.any { it.contains("star_count_filter") }, "was: $inert")
    }

    @Test
    fun `a ceiling alone is a real window`() {
        val inert = inertOf(
            request.repoSearch.copy(
                starCountFilter = request.repoSearch.starCountFilter.copy(enabled = true, minStars = 0, maxStars = 5000)
            )
        )

        assertEquals(emptyList(), inert)
    }

    @Test
    fun `a filter that is switched off is never inert`() {
        val inert = inertOf(
            request.repoSearch.copy(
                hasDependencyFilter = request.repoSearch.hasDependencyFilter.copy(
                    enabled = false, hasAllDependencies = emptyList(), hasAtLeastOneDependencies = emptyList(),
                )
            )
        )

        assertEquals(emptyList(), inert)
    }
}
