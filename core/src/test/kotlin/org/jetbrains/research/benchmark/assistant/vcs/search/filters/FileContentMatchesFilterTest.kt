package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class FileContentMatchesFilterTest : RepositoryFilterTest() {

    private val frameworkGroup = FileContentMatchesFilter.Group(Regex("(?i)fastapi"), Regex("(?i)flask"), Regex("(?i)django"))
    private val dbGroup = FileContentMatchesFilter.Group(Regex("(?i)sqlalchemy"), Regex("(?i)psycopg2"), Regex("(?i)pymongo"))

    @Test
    fun `accepts repository whose manifest satisfies all groups`() = runTest {
        val repoService = createMockRepoService(
            filePaths = setOf("requirements.txt", "app/main.py"),
            getFileContent = { path -> if (path.endsWith("requirements.txt")) "fastapi==0.110\npsycopg2-binary==2.9\n" else "" },
        )
        val filter = FileContentMatchesFilter(
            filePathSuffixes = listOf("requirements.txt"),
            requiredGroups = listOf(frameworkGroup, dbGroup),
            repoService = repoService,
        )

        assertTrue(filter.validate(createMockRepository()), "Repo with both a framework and a DB driver should be accepted")
    }

    @Test
    fun `rejects repository matching only one group`() = runTest {
        val repoService = createMockRepoService(
            filePaths = setOf("requirements.txt"),
            getFileContent = { "fastapi==0.110\nrequests==2.31\n" }, // framework but no DB
        )
        val filter = FileContentMatchesFilter(
            filePathSuffixes = listOf("requirements.txt"),
            requiredGroups = listOf(frameworkGroup, dbGroup),
            repoService = repoService,
        )

        assertFalse(filter.validate(createMockRepository()), "Repo with a framework but no DB driver should be rejected")
    }

    @Test
    fun `combines content across multiple matched files`() = runTest {
        val repoService = createMockRepoService(
            filePaths = setOf("requirements.txt", "requirements-dev.txt"),
            getFileContent = { path ->
                when {
                    path.endsWith("requirements-dev.txt") -> "sqlalchemy==2.0\n"
                    path.endsWith("requirements.txt") -> "flask==3.0\n"
                    else -> ""
                }
            },
        )
        val filter = FileContentMatchesFilter(
            filePathSuffixes = listOf("requirements.txt", "requirements-dev.txt"),
            requiredGroups = listOf(frameworkGroup, dbGroup),
            repoService = repoService,
        )

        assertTrue(filter.validate(createMockRepository()), "Groups satisfied across different files should be accepted")
    }

    @Test
    fun `rejects repository with no matching files`() = runTest {
        val repoService = createMockRepoService(filePaths = setOf("src/main.py", "README.md"))
        val filter = FileContentMatchesFilter(
            filePathSuffixes = listOf("requirements.txt", "pyproject.toml"),
            requiredGroups = listOf(dbGroup),
            repoService = repoService,
        )

        assertFalse(filter.validate(createMockRepository()), "Repo without any manifest file should be rejected")
    }

    @Test
    fun `accepts a module-level manifest at depth 2`() = runTest {
        val repoService = createMockRepoService(
            filePaths = setOf("api/requirements.txt"), // depth 2: root + one module dir
            getFileContent = { "fastapi==0.110\npsycopg2==2.9\n" },
        )
        val filter = FileContentMatchesFilter(
            filePathSuffixes = listOf("requirements.txt"),
            requiredGroups = listOf(frameworkGroup, dbGroup),
            repoService = repoService,
        )

        assertTrue(filter.validate(createMockRepository()), "A manifest in a module directory (depth 2) should be considered")
    }

    @Test
    fun `matches split requirements file via multi-segment suffix at depth 2`() = runTest {
        val repoService = createMockRepoService(
            filePaths = setOf("requirements/base.txt"), // depth 2
            getFileContent = { "django==5.0\npsycopg2==2.9\n" },
        )
        val filter = FileContentMatchesFilter(
            filePathSuffixes = listOf("requirements/base.txt"),
            requiredGroups = listOf(frameworkGroup, dbGroup),
            repoService = repoService,
        )

        assertTrue(filter.validate(createMockRepository()), "A requirements/ split file at root should be matched")
    }

    @Test
    fun `ignores manifests deeper than the depth limit`() = runTest {
        val repoService = createMockRepoService(
            filePaths = setOf("services/api/requirements.txt"),
            getFileContent = { "fastapi==0.110\npsycopg2==2.9\n" },
        )
        val filter = FileContentMatchesFilter(
            filePathSuffixes = listOf("requirements.txt"),
            requiredGroups = listOf(frameworkGroup, dbGroup),
            repoService = repoService,
            maxDepth = 2,
        )

        assertFalse(filter.validate(createMockRepository()), "A manifest below the depth limit should be ignored")
    }

    @Test
    fun `matches an explicitly provided full path regardless of depth`() = runTest {
        val repoService = createMockRepoService(
            filePaths = setOf("services/api/requirements.txt"),
            getFileContent = { "fastapi==0.110\npsycopg2==2.9\n" },
        )
        val filter = FileContentMatchesFilter(
            // The user asked for this exact file, so depth should not exclude it.
            filePathSuffixes = listOf("services/api/requirements.txt"),
            requiredGroups = listOf(frameworkGroup, dbGroup),
            repoService = repoService,
            maxDepth = 2,
        )

        assertTrue(filter.validate(createMockRepository()), "An explicitly provided full path should match regardless of depth")
    }

    @Test
    fun `ignores a path deeper than an explicitly provided full path`() = runTest {
        val repoService = createMockRepoService(
            // Deeper than the provided full path: matched only by suffix, so the depth limit applies.
            filePaths = setOf("app/services/api/requirements.txt"),
            getFileContent = { "fastapi==0.110\npsycopg2==2.9\n" },
        )
        val filter = FileContentMatchesFilter(
            filePathSuffixes = listOf("services/api/requirements.txt"),
            requiredGroups = listOf(frameworkGroup, dbGroup),
            repoService = repoService,
            maxDepth = 2,
        )

        assertFalse(filter.validate(createMockRepository()), "A path deeper than the provided full path should be ignored")
    }

    @Test
    fun `matches files paths at a different depth than the filePathSuffixes`() = runTest {
        val repoService = createMockRepoService(
            filePaths = setOf("app/services/api/requirements.txt"),
            getFileContent = { "fastapi==0.110\npsycopg2==2.9\n" },
        )
        val filter = FileContentMatchesFilter(
            filePathSuffixes = listOf("services/api/requirements.txt"),
            requiredGroups = listOf(frameworkGroup, dbGroup),
            repoService = repoService,
            maxDepth = 4,
        )

        assertTrue(filter.validate(createMockRepository()))
    }

    @Test
    fun `accepts any repository when no pattern groups are given`() = runTest {
        val repoService = createMockRepoService(filePaths = setOf("requirements.txt"))
        val filter = FileContentMatchesFilter(
            filePathSuffixes = listOf("requirements.txt"),
            requiredGroups = emptyList(),
            repoService = repoService,
        )

        assertTrue(filter.validate(createMockRepository()), "Empty pattern groups should accept everything")
    }
}
