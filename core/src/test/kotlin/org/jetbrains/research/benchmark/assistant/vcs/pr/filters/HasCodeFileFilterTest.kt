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
class HasCodeFileFilterTest : PullRequestFilterTest() {

    val mockPrService = mockk<PRService>()
    val pr = TestDataFactory.dummyPullRequest()

    @Test
    fun `filter accepts PR with code files`() = runTest {
        val filter = HasCodeFileFilter(listOf(".kt", ".java"), mockPrService)
        // Mock the PRService to return code files
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                newPath = "src/main/kotlin/Example.kt",
                diff = "",
                oldPath = "src/main/kotlin/Example.kt"
            ),
            FilePatch(
                newPath = "src/main/java/Example.java",
                diff = "",
                oldPath = "src/main/java/Example.java"
            )
        )

        val result = filter.validate(pr)
        assertTrue(result, "PR with code files should be accepted")
    }

    @Test
    fun `filter rejects PR with only test files`() = runTest {
        val filter = HasCodeFileFilter(listOf(".kt", ".java"), mockPrService)
        // Mock the PRService to return test files
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                newPath = "src/test/kotlin/ExampleTest.kt",
                diff = "",
                oldPath = "src/test/kotlin/ExampleTest.kt"
            ),
            FilePatch(
                newPath = "src/test/java/ExampleTest.java",
                diff = "",
                oldPath = "src/test/java/ExampleTest.java"
            )
        )

        val result = filter.validate(pr)

        assertFalse(result, "PR with only test files should be rejected")
    }

    @Test
    fun `filter rejects PR with only Test java files`() = runTest {
        val filter = HasCodeFileFilter(listOf(".java"), mockPrService)
        // Mock the PRService to return Test.java file
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                newPath = "src/main/java/ExampleTest.java",
                diff = "",
                oldPath = "src/main/java/ExampleTest.java"
            )
        )

        val result = filter.validate(pr)

        assertFalse(result, "PR with only Test.java files should be rejected")
    }

    @Test
    fun `filter accepts PR with mixed files`() = runTest {
        val filter = HasCodeFileFilter(listOf(".kt", ".java"), mockPrService)
        // Mock the PRService to return mixed files
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                newPath = "src/main/kotlin/Example.kt",
                diff = "",
                oldPath = "src/main/kotlin/Example.kt"
            ),
            FilePatch(
                newPath = "src/test/kotlin/ExampleTest.kt",
                diff = "",
                oldPath = "src/test/kotlin/ExampleTest.kt"
            )
        )

        val result = filter.validate(pr)

        assertTrue(result, "PR with both code and test files should be accepted")
    }

    @Test
    fun `filter rejects PR with changed files that do not match the file extensions`() = runTest {
        val filter = HasCodeFileFilter(listOf(".kt"), mockPrService)
        // Mock the PRService to return Java file
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                newPath = "src/main/kotlin/Example.java",
                diff = "",
                oldPath = "src/main/kotlin/Example.java"
            )
        )

        val result = filter.validate(pr)

        assertFalse(result, "PR with code files that do not match the extensions should be rejected")
    }

    @Test
    fun `filter accepts PR with renamed code file`() = runTest {
        val filter = HasCodeFileFilter(listOf(".kt"), mockPrService)
        // Mock the PRService to return a renamed code file
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                newPath = "src/main/kotlin/NewExample.kt",
                diff = "",
                oldPath = "src/main/kotlin/OldExample.kt"
            )
        )

        val result = filter.validate(pr)

        assertTrue(result, "PR with renamed code file should be accepted")
    }

    @Test
    fun `filter rejects PR with renamed test file`() = runTest {
        val filter = HasCodeFileFilter(listOf(".kt"), mockPrService)
        // Mock the PRService to return a renamed test file
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                newPath = "src/test/kotlin/NewExampleTest.kt",
                diff = "",
                oldPath = "src/test/kotlin/OldExampleTest.kt"
            )
        )

        val result = filter.validate(pr)

        assertFalse(result, "PR with only renamed test file should be rejected")
    }

    @Test
    fun `filter rejects PR with file moved from test to code directory`() = runTest {
        val filter = HasCodeFileFilter(listOf(".kt"), mockPrService)
        // Mock the PRService to return a file moved from test to code directory
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                newPath = "src/main/kotlin/Example.kt",
                diff = "",
                oldPath = "src/test/kotlin/ExampleTest.kt"
            )
        )

        val result = filter.validate(pr)

        assertFalse(result, "PR with file moved from test to code directory should be rejected")
    }

    @Test
    fun `filter rejects PR with file moved from code to test directory`() = runTest {
        val filter = HasCodeFileFilter(listOf(".kt"), mockPrService)
        // Mock the PRService to return a file moved from code to test directory
        coEvery { mockPrService.getFilePatches(any()) } returns listOf(
            FilePatch(
                newPath = "src/test/kotlin/ExampleTest.kt",
                diff = "",
                oldPath = "src/main/kotlin/Example.kt"
            )
        )

        val result = filter.validate(pr)

        assertFalse(result, "PR with file moved from code to test directory should be rejected")
    }
}
