package org.jetbrains.research.benchmark.assistant.util

import org.jetbrains.research.benchmark.assistant.agent.micro.judge.patchclassifier.FilePatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PatchParserTest {

    @Test
    fun `test parseFilePatches with single file patch`() {
        val singleFileDiff = """
            diff --git a/src/main/kotlin/example/Example.kt b/src/main/kotlin/example/Example.kt
            index 1234567..abcdefg 100644
            --- a/src/main/kotlin/example/Example.kt
            +++ b/src/main/kotlin/example/Example.kt
            @@ -1,5 +1,5 @@
             package example

            -class Example {
            +class ExampleRenamed {
                 // Some code
             }
        """.trimIndent()

        val result = PatchParser.parseFilePatches(singleFileDiff)

        assertEquals(1, result.size, "Should parse exactly one file patch")

        val filePatch = result.first()
        assertEquals("src/main/kotlin/example/Example.kt", filePatch.oldPath, "Old path should match")
        assertEquals("src/main/kotlin/example/Example.kt", filePatch.newPath, "New path should match")
        assertTrue(filePatch.diff.contains("diff --git"), "Diff content should contain the header")
        assertTrue(filePatch.diff.contains("-class Example"), "Diff content should contain removed line")
        assertTrue(filePatch.diff.contains("+class ExampleRenamed"), "Diff content should contain added line")
    }

    @Test
    fun `test parseFilePatches with multiple file patches`() {
        val multiFileDiff = """
            diff --git a/src/main/kotlin/example/Example.kt b/src/main/kotlin/example/Example.kt
            index 1234567..abcdefg 100644
            --- a/src/main/kotlin/example/Example.kt
            +++ b/src/main/kotlin/example/Example.kt
            @@ -1,5 +1,5 @@
             package example

            -class Example {
            +class ExampleRenamed {
                 // Some code
             }
            diff --git a/src/main/kotlin/example/AnotherFile.kt b/src/main/kotlin/example/AnotherFile.kt
            index 7654321..gfedcba 100644
            --- a/src/main/kotlin/example/AnotherFile.kt
            +++ b/src/main/kotlin/example/AnotherFile.kt
            @@ -1,3 +1,4 @@
             package example

             // This is another file
            +// With a new comment
        """.trimIndent()

        val result = PatchParser.parseFilePatches(multiFileDiff)

        assertEquals(2, result.size, "Should parse exactly two file patches")

        val firstPatch = result[0]
        assertEquals("src/main/kotlin/example/Example.kt", firstPatch.oldPath, "First patch old path should match")
        assertEquals("src/main/kotlin/example/Example.kt", firstPatch.newPath, "First patch new path should match")
        assertTrue(firstPatch.diff.contains("-class Example"), "First patch diff should contain removed line")

        val secondPatch = result[1]
        assertEquals("src/main/kotlin/example/AnotherFile.kt", secondPatch.oldPath, "Second patch old path should match")
        assertEquals("src/main/kotlin/example/AnotherFile.kt", secondPatch.newPath, "Second patch new path should match")
        assertTrue(secondPatch.diff.contains("+// With a new comment"), "Second patch diff should contain added line")
    }

    @Test
    fun `test parseFilePatches with renamed file`() {
        val renamedFileDiff = """
            diff --git a/src/main/kotlin/example/OldName.kt b/src/main/kotlin/example/NewName.kt
            similarity index 95%
            rename from src/main/kotlin/example/OldName.kt
            rename to src/main/kotlin/example/NewName.kt
            index 1234567..abcdefg 100644
            --- a/src/main/kotlin/example/OldName.kt
            +++ b/src/main/kotlin/example/NewName.kt
            @@ -1,5 +1,5 @@
             package example

            -class OldName {
            +class NewName {
                 // Some code
             }
        """.trimIndent()

        val result = PatchParser.parseFilePatches(renamedFileDiff)

        assertEquals(1, result.size, "Should parse exactly one file patch")

        val filePatch = result.first()
        assertEquals("src/main/kotlin/example/OldName.kt", filePatch.oldPath, "Old path should match")
        assertEquals("src/main/kotlin/example/NewName.kt", filePatch.newPath, "New path should match")
        assertTrue(filePatch.diff.contains("rename from"), "Diff content should contain rename information")
    }

    @Test
    fun `test parseFilePatches with empty diff`() {
        val emptyDiff = ""

        val result = PatchParser.parseFilePatches(emptyDiff)

        assertTrue(result.isEmpty(), "Should return empty list for empty diff")
    }

    @Test
    fun `test parseFilePatches with malformed header throws error`() {
        val malformedDiff = """
            diff --git malformed/header/without/a/and/b/prefixes
            index 1234567..abcdefg 100644
            --- a/src/main/kotlin/example/Example.kt
            +++ b/src/main/kotlin/example/Example.kt
            @@ -1,5 +1,5 @@
             package example

            -class Example {
            +class ExampleRenamed {
                 // Some code
             }
        """.trimIndent()

        assertFailsWith<IllegalStateException>("Should throw error for malformed header") {
            PatchParser.parseFilePatches(malformedDiff)
        }
    }

    @Test
    fun `test parseFilePatches removes commit headers`() {
        val diffWithCommitHeader = """
            From bab11aca012629bb6e46b3dc50f8cfde01e55551 Mon Sep 17 00:00:00 2001
            From: Test User <test@example.com>
            Date: Thu, 11 Dec 2025 21:20:56 +0100
            Subject: [PATCH] bug fix
            
            diff --git a/src/main/java/org/example/Calc.java b/src/main/java/org/example/Calc.java
            index 115ba5f..946b9a4 100644
            --- a/src/main/java/org/example/Calc.java
            +++ b/src/main/java/org/example/Calc.java
            @@ -3,7 +3,7 @@
             public class Calc {
                 // bug here
                 public int sum(int a, int b) {
            -        return a - b;
            +        return a + b;
                 }
             
                 public int mul(int a, int b) {
        """.trimIndent()

        val expected = diffWithCommitHeader.lines().drop(5).joinToString("\n")

        assertEquals(
            listOf(FilePatch(newPath = "src/main/java/org/example/Calc.java", diff = expected)),
            PatchParser.parseFilePatches(diffWithCommitHeader)
            )
    }
}
