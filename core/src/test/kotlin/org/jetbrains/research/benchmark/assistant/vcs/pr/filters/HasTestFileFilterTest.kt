package org.jetbrains.research.benchmark.assistant.vcs.pr.filters

import io.mockk.coEvery
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory
import org.jetbrains.research.benchmark.assistant.vcs.pr.PRService
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class HasTestFileFilterTest : PullRequestFilterTest() {

    val mockPrService = mockk<PRService>()
    val pr = TestDataFactory.dummyPullRequest()

    @Test
    fun `test filter accepts PR with test files of supported extensions`() = runTest {
        val filter = HasTestFileFilter(listOf(".kt", ".java"), mockPrService)
        // Mock the PRService to return test files with supported extensions
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                diff = "",
                oldPath = "src/test/kotlin/ExampleTest.kt",
                newPath = "src/test/kotlin/ExampleTest.kt"
            ),
            FilePatch(
                diff = "",
                oldPath = "src/test/java/ExampleTest.java",
                newPath = "src/test/java/ExampleTest.java"
            )
        )

        val result = filter.validate(pr)

        assertTrue(result, "PR with test files of supported extensions should be accepted")
    }

    @Test
    fun `test filter rejects PR with only code files`() = runTest {
        val filter = HasTestFileFilter(listOf(".kt", ".java"), mockPrService)
        // Mock the PRService to return code files
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                diff = "",
                oldPath = "src/main/kotlin/Example.kt",
                newPath = "src/main/kotlin/Example.kt"
            ),
            FilePatch(
                diff = "",
                oldPath = "src/main/java/Example.java",
                newPath = "src/main/java/Example.java"
            )
        )

        val result = filter.validate(pr)

        assertFalse(result, "PR with only code files should be rejected")
    }

    @Test
    fun `test filter rejects PR with test files of unsupported extensions`() = runTest {
        val filter = HasTestFileFilter(listOf(".kt", ".java"), mockPrService)
        // Mock the PRService to return test files with unsupported extensions
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                diff = "",
                oldPath = "src/test/python/ExampleTest.py",
                newPath = "src/test/python/ExampleTest.py"
            ),
            FilePatch(
                diff = "",
                oldPath = "src/test/javascript/ExampleTest.js",
                newPath = "src/test/javascript/ExampleTest.js"
            )
        )

        val result = filter.validate(pr)

        assertFalse(result, "PR with test files of unsupported extensions should be rejected")
    }

    @Test
    fun `test filter accepts PR with mixed files including supported test files`() = runTest {
        val filter = HasTestFileFilter(listOf(".kt", ".java"), mockPrService)
        // Mock the PRService to return mixed files
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                diff = "",
                oldPath = "src/main/kotlin/Example.kt",
                newPath = "src/main/kotlin/Example.kt"
            ),
            FilePatch(
                diff = "",
                oldPath = "src/test/kotlin/ExampleTest.kt",
                newPath = "src/test/kotlin/ExampleTest.kt"
            )
        )

        val result = filter.validate(pr)

        assertTrue(result, "PR with mixed files including supported test files should be accepted")
    }

    @Test
    fun `test filter with different file extensions`() = runTest {
        val filter = HasTestFileFilter(listOf(".py", ".js"), mockPrService)
        // Mock the PRService to return test files with specified extensions
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                diff = "",
                oldPath = "src/test/python/ExampleTest.py",
                newPath = "src/test/python/ExampleTest.py"
            ),
            FilePatch(
                diff = "",
                oldPath = "src/test/javascript/ExampleTest.js",
                newPath = "src/test/javascript/ExampleTest.js"
            )
        )

        val result = filter.validate(pr)

        assertTrue(result, "PR with test files of specified extensions should be accepted")
    }

    @Test
    fun `test filter accepts PR with renamed test file`() = runTest {
        val filter = HasTestFileFilter(listOf(".kt"), mockPrService)
        // Mock the PRService to return a renamed test file
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                diff = "",
                oldPath = "src/test/kotlin/OldExampleTest.kt",
                newPath = "src/test/kotlin/NewExampleTest.kt"
            )
        )

        val result = filter.validate(pr)

        assertTrue(result, "PR with renamed test file should be accepted")
    }

    @Test
    fun `test filter rejects PR with renamed code file`() = runTest {
        val filter = HasTestFileFilter(listOf(".kt"), mockPrService)
        // Mock the PRService to return a renamed code file
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                diff = "",
                oldPath = "src/main/kotlin/OldExample.kt",
                newPath = "src/main/kotlin/NewExample.kt"
            )
        )

        val result = filter.validate(pr)

        assertFalse(result, "PR with only renamed code file should be rejected")
    }

    @Test
    fun `test filter rejects PR with file moved from code to test directory`() = runTest {
        val filter = HasTestFileFilter(listOf(".kt"), mockPrService)
        // Mock the PRService to return a file moved from code to test directory
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                diff = "",
                oldPath = "src/main/kotlin/Example.kt",
                newPath = "src/test/kotlin/ExampleTest.kt"
            )
        )

        val result = filter.validate(pr)

        assertFalse(result, "PR with file moved from code to test directory should be rejected")
    }

    @Test
    fun `test filter rejects PR with file moved from test to code directory`() = runTest {
        val filter = HasTestFileFilter(listOf(".kt"), mockPrService)
        // Mock the PRService to return a file moved from test to code directory
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                diff = "",
                oldPath = "src/test/kotlin/ExampleTest.kt",
                newPath = "src/main/kotlin/Example.kt"
            )
        )

        val result = filter.validate(pr)

        assertFalse(result, "PR with file moved from test to code directory should be rejected")
    }
}
