package org.jetbrains.research.benchmark.assistant.docker.action

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class CleanPatchTest {

    @Test
    fun `keeps trailing whitespace of context lines`() {
        val patch = "diff --git a/A.kt b/A.kt\n--- a/A.kt\n+++ b/A.kt\n@@ -1,3 +1,3 @@\n   \n-old\n+new\n"
        assertEquals(patch, cleanPatch(patch))
    }

    @Test
    fun `ends with a newline`() {
        assertEquals("x\n", cleanPatch("x"))
    }

    @Test
    fun `keeps a final blank context line without its space`() {
        val patch = "diff --git a/A.kt b/A.kt\n--- a/A.kt\n+++ b/A.kt\n@@ -1,2 +1,2 @@\n-old\n+new\n\n"
        assertEquals(patch, cleanPatch(patch))
    }

    @Test
    fun `blank patch is empty`() {
        assertEquals("", cleanPatch(" \n\n"))
    }
}
