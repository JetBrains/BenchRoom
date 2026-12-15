package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder
import kotlin.test.Test
import kotlin.test.assertEquals

class ExecutionValidationAgentImplTest {

    // --- helpers ---

    private fun patch(vararg files: Pair<String, String>): String = buildString {
        for ((oldPath, newPath) in files) {
            appendLine("diff --git a/$oldPath b/$newPath")
            appendLine("--- a/$oldPath")
            appendLine("+++ b/$newPath")
            appendLine("@@ -1 +1 @@")
            appendLine("-old")
            appendLine("+new")
        }
    }

    private fun taskBuilder(codePatch: String? = null, testPatch: String? = null): SWETaskBuilder {
        val builder = SWETaskBuilder(owner = "owner", repoName = "repo", changeId = "1")
        builder.codeChange.codePatch = codePatch
        builder.codeChange.testPatch = testPatch
        return builder
    }

    // --- tests ---
    @Test
    fun `modifiedFiles returns paths from codePatch when only codePatch is set`() {
        val builder = taskBuilder(codePatch = patch("src/Foo.java" to "src/Foo.java"))

        assertEquals(setOf("src/Foo.java"), builder.codeChange.modifiedFiles())
    }

    @Test
    fun `modifiedFiles returns paths from testPatch when only testPatch is set`() {
        val builder = taskBuilder(testPatch = patch("src/FooTest.java" to "src/FooTest.java"))

        assertEquals(setOf("src/FooTest.java"), builder.codeChange.modifiedFiles())
    }

    @Test
    fun `modifiedFiles returns union of paths from both patches`() {
        val builder = taskBuilder(
            codePatch = patch("src/Foo.java" to "src/Foo.java"),
            testPatch = patch("src/FooTest.java" to "src/FooTest.java"),
        )

        assertEquals(setOf("src/Foo.java", "src/FooTest.java"), builder.codeChange.modifiedFiles())
    }

    @Test
    fun `modifiedFiles includes both old and new paths when a file is renamed`() {
        val builder = taskBuilder(codePatch = patch("src/Old.java" to "src/New.java"))

        assertEquals(setOf("src/Old.java", "src/New.java"), builder.codeChange.modifiedFiles())
    }

    @Test
    fun `modifiedFiles returns all paths when codePatch modifies multiple files`() {
        val builder = taskBuilder(codePatch = patch("src/A.java" to "src/A.java", "src/B.java" to "src/B.java"))

        assertEquals(setOf("src/A.java", "src/B.java"), builder.codeChange.modifiedFiles())
    }
}
