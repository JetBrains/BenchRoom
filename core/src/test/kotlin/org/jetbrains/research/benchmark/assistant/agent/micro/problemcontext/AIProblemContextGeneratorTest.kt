package org.jetbrains.research.benchmark.assistant.agent.micro.problemcontext

import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FileChangeMode
import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import org.jetbrains.research.benchmark.assistant.vcs.repository.FakeRepoService
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val OWNER = "owner"
private const val REPO = "repo"
private const val SHA = "abc123"

class AIProblemContextGeneratorTest {

    private val repoService = FakeRepoService()

    private val simpleDiff = """
        diff --git a/src/Foo.kt b/src/Foo.kt
        @@ -3,3 +3,3 @@
         line2
        -line3
        +line3modified
         line4
    """.trimIndent()

    // ── extractOldLineRanges ───────────────────────────────────────────────────

    @Test
    fun `extractOldLineRanges - single hunk with explicit count`() {
        val diff = "@@ -5,3 +5,4 @@\n-old\n+new"
        assertEquals(listOf(5 until 8), extractOldLineRanges(diff))
    }

    @Test
    fun `extractOldLineRanges - single hunk without count defaults to 1`() {
        val diff = "@@ -10 +10,2 @@\n+new line"
        assertEquals(listOf(10 until 11), extractOldLineRanges(diff))
    }

    @Test
    fun `extractOldLineRanges - multiple hunks`() {
        val diff = """
            @@ -1,4 +1,5 @@
             context
            -old1
            +new1
            @@ -20,3 +21,3 @@
             context
            -old2
            +new2
        """.trimIndent()
        assertEquals(listOf(1 until 5, 20 until 23), extractOldLineRanges(diff))
    }

    @Test
    fun `extractOldLineRanges - count zero (pure insertion)`() {
        val diff = "@@ -5,0 +6,2 @@\n+added1\n+added2"
        assertEquals(listOf(IntRange.EMPTY), extractOldLineRanges(diff))
    }

    @Test
    fun `extractOldLineRanges - empty diff returns empty list`() {
        assertTrue(extractOldLineRanges("").isEmpty())
    }

    @Test
    fun `extractOldLineRanges - diff with no hunk headers returns empty list`() {
        val diff = "diff --git a/Foo.kt b/Foo.kt\nindex abc..def 100644\n--- a/Foo.kt\n+++ b/Foo.kt"
        assertTrue(extractOldLineRanges(diff).isEmpty())
    }

    // ── clipFileContent ────────────────────────────────────────────────────────

    private val tenLines = (1..10).joinToString("\n") { "line$it" }

    @Test
    fun `clipFileContent - empty ranges returns full content`() {
        assertEquals(tenLines, clipFileContent(tenLines, emptyList()))
    }

    @Test
    fun `clipFileContent - single range in the middle with context`() {
        val result = clipFileContent(tenLines, listOf(5 until 6), contextLines = 2)
        assertEquals("line3\nline4\nline5\nline6\nline7", result)
    }

    @Test
    fun `clipFileContent - context clamped at start of file`() {
        val result = clipFileContent(tenLines, listOf(1 until 2), contextLines = 3)
        assertEquals("line1\nline2\nline3\nline4", result)
    }

    @Test
    fun `clipFileContent - context clamped at end of file`() {
        val result = clipFileContent(tenLines, listOf(10 until 11), contextLines = 3)
        assertEquals("line7\nline8\nline9\nline10", result)
    }

    @Test
    fun `clipFileContent - two distant ranges produce separator`() {
        val result = clipFileContent(tenLines, listOf(2 until 3, 9 until 10), contextLines = 1)
        assertEquals("line1\nline2\nline3\n...\nline8\nline9\nline10", result)
    }

    @Test
    fun `clipFileContent - two nearby ranges are merged`() {
        val result = clipFileContent(tenLines, listOf(2 until 3, 5 until 6), contextLines = 2)
        assertEquals("line1\nline2\nline3\nline4\nline5\nline6\nline7", result)
    }

    @Test
    fun `clipFileContent - range spanning multiple lines`() {
        val result = clipFileContent(tenLines, listOf(4 until 7), contextLines = 1)
        assertEquals("line3\nline4\nline5\nline6\nline7", result)
    }

    @Test
    fun `clipFileContent - three ranges where middle two merge but first stays separate`() {
        val result = clipFileContent(tenLines, listOf(1 until 2, 5 until 6, 6 until 7), contextLines = 1)
        assertEquals("line1\nline2\n...\nline4\nline5\nline6\nline7", result)
    }

    @Test
    fun `clipFileContent - single line file`() {
        val result = clipFileContent("only line", listOf(1 until 2), contextLines = 3)
        assertEquals("only line", result)
    }

    @Test
    fun `clipFileContent - ranges entirely beyond file content returns full content`() {
        val shortContent = "only one line"
        val result = clipFileContent(shortContent, listOf(74 until 92), contextLines = 3)
        assertEquals("only one line", result)
    }

    // ── buildFilePatchSection - ADDED ──────────────────────────────────────────

    @Test
    fun `ADDED - header contains newPath`() = runTest {
        val patch = FilePatch(newPath = "src/NewFile.kt", diff = simpleDiff, mode = FileChangeMode.ADDED)
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertContains(result, "### src/NewFile.kt")
    }

    @Test
    fun `ADDED - output states file was added`() = runTest {
        val patch = FilePatch(newPath = "src/NewFile.kt", diff = simpleDiff, mode = FileChangeMode.ADDED)
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertContains(result, "This file was added.")
    }

    @Test
    fun `ADDED - diff block is included`() = runTest {
        val patch = FilePatch(newPath = "src/NewFile.kt", diff = simpleDiff, mode = FileChangeMode.ADDED)
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertContains(result, simpleDiff)
    }

    @Test
    fun `ADDED - does not include content before change section`() = runTest {
        val patch = FilePatch(newPath = "src/NewFile.kt", diff = simpleDiff, mode = FileChangeMode.ADDED)
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertFalse(result.contains("Relevant content before the change"))
    }

    // ── buildFilePatchSection - DELETED ────────────────────────────────────────

    @Test
    fun `DELETED - header contains oldPath`() = runTest {
        val patch = FilePatch(newPath = "src/OldFile.kt", diff = simpleDiff, mode = FileChangeMode.DELETED)
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertContains(result, "### src/OldFile.kt")
    }

    @Test
    fun `DELETED - output states file was deleted`() = runTest {
        val patch = FilePatch(newPath = "src/OldFile.kt", diff = simpleDiff, mode = FileChangeMode.DELETED)
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertContains(result, "This file was deleted.")
    }

    @Test
    fun `DELETED - diff block is included`() = runTest {
        val patch = FilePatch(newPath = "src/OldFile.kt", diff = simpleDiff, mode = FileChangeMode.DELETED)
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertContains(result, simpleDiff)
    }

    @Test
    fun `DELETED - does not include content before change section`() = runTest {
        val patch = FilePatch(newPath = "src/OldFile.kt", diff = simpleDiff, mode = FileChangeMode.DELETED)
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertFalse(result.contains("Relevant content before the change"))
    }

    // ── buildFilePatchSection - MODIFIED ───────────────────────────────────────

    @Test
    fun `MODIFIED - header contains newPath`() = runTest {
        val patch = FilePatch(newPath = "src/Foo.kt", diff = simpleDiff, mode = FileChangeMode.MODIFIED)
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertContains(result, "### src/Foo.kt")
    }

    @Test
    fun `MODIFIED - output states file is modified`() = runTest {
        val patch = FilePatch(newPath = "src/Foo.kt", diff = simpleDiff, mode = FileChangeMode.MODIFIED)
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertContains(result, "This file is modified.")
    }

    @Test
    fun `MODIFIED - includes clipped content section when file is found`() = runTest {
        val fileContent = (1..10).joinToString("\n") { "line$it" }
        repoService.addFiles(OWNER, REPO, mapOf("src/Foo.kt" to fileContent))
        val diff = "diff --git a/src/Foo.kt b/src/Foo.kt\n@@ -5,1 +5,1 @@\n-line5\n+line5modified"
        val patch = FilePatch(newPath = "src/Foo.kt", diff = diff, mode = FileChangeMode.MODIFIED)
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertContains(result, "Relevant content before the change:")
        assertContains(result, "line5")
    }

    @Test
    fun `MODIFIED - clipped content excludes lines far from the changed hunk`() = runTest {
        val fileContent = (1..20).joinToString("\n") { "line$it" }
        repoService.addFiles(OWNER, REPO, mapOf("src/Foo.kt" to fileContent))
        val diff = "diff --git a/src/Foo.kt b/src/Foo.kt\n@@ -10,1 +10,1 @@\n-line10\n+line10modified"
        val patch = FilePatch(newPath = "src/Foo.kt", diff = diff, mode = FileChangeMode.MODIFIED)
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertContains(result, "line10")
        assertFalse(result.contains("line1\n"))  // too far before hunk
        assertFalse(result.contains("line20"))   // too far after hunk
    }

    @Test
    fun `MODIFIED - skips content section when file is not found`() = runTest {
        val patch = FilePatch(newPath = "src/Foo.kt", diff = simpleDiff, mode = FileChangeMode.MODIFIED)
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertFalse(result.contains("Relevant content before the change"))
        assertContains(result, "Applied diff:")
    }

    @Test
    fun `MODIFIED - always includes diff block`() = runTest {
        val patch = FilePatch(newPath = "src/Foo.kt", diff = simpleDiff, mode = FileChangeMode.MODIFIED)
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertContains(result, "Applied diff:")
        assertContains(result, simpleDiff)
    }

    // ── buildFilePatchSection - RENAMED ────────────────────────────────────────

    @Test
    fun `RENAMED - header shows oldPath arrow newPath`() = runTest {
        val patch = FilePatch(
            newPath = "src/NewName.kt",
            diff = simpleDiff,
            oldPath = "src/OldName.kt",
            mode = FileChangeMode.RENAMED
        )
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertContains(result, "### src/OldName.kt → src/NewName.kt")
    }

    @Test
    fun `RENAMED - output states file was renamed`() = runTest {
        val patch = FilePatch(
            newPath = "src/NewName.kt",
            diff = simpleDiff,
            oldPath = "src/OldName.kt",
            mode = FileChangeMode.RENAMED
        )
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertContains(result, "This file was renamed.")
    }

    @Test
    fun `RENAMED - includes diff block`() = runTest {
        val patch = FilePatch(
            newPath = "src/NewName.kt",
            diff = simpleDiff,
            oldPath = "src/OldName.kt",
            mode = FileChangeMode.RENAMED
        )
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertContains(result, simpleDiff)
    }

    @Test
    fun `RENAMED - does not include content before change section`() = runTest {
        val patch = FilePatch(
            newPath = "src/NewName.kt",
            diff = simpleDiff,
            oldPath = "src/OldName.kt",
            mode = FileChangeMode.RENAMED
        )
        val result = buildFilePatchSection(patch, repoService, OWNER, REPO, SHA)
        assertFalse(result.contains("Relevant content before the change"))
    }
}
