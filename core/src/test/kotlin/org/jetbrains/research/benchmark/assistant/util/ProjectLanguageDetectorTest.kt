package org.jetbrains.research.benchmark.assistant.util

import kotlin.test.Test
import kotlin.test.assertEquals

class ProjectLanguageDetectorTest {
    private val detector = ProjectLanguageDetector()

    @Test
    fun `detects language from common source extensions`() {
        assertEquals(ProjectLanguage.Kotlin, detector.detectFromFileExtensions(listOf("src/Main.kt")))
        assertEquals(ProjectLanguage.Java, detector.detectFromFileExtensions(listOf("src/Main.java")))
        assertEquals(ProjectLanguage.CPP, detector.detectFromFileExtensions(listOf("src/Main.cpp")))
        assertEquals(ProjectLanguage.CSharp, detector.detectFromFileExtensions(listOf("src/Main.cs")))
        assertEquals(ProjectLanguage.Go, detector.detectFromFileExtensions(listOf("src/main.go")))
        assertEquals(ProjectLanguage.Swift, detector.detectFromFileExtensions(listOf("src/main.swift")))
        assertEquals(ProjectLanguage.Rust, detector.detectFromFileExtensions(listOf("src/main.rs")))
        assertEquals(ProjectLanguage.Scala, detector.detectFromFileExtensions(listOf("src/Main.scala")))
    }

    @Test
    fun `uses the most common extension and returns unknown when none are recognized`() {
        assertEquals(
            ProjectLanguage.Kotlin,
            detector.detectFromFileExtensions(listOf("src/Main.kt", "src/Test.kt", "src/script.py")),
        )
        assertEquals(ProjectLanguage.Unknown, detector.detectFromFileExtensions(emptyList()))
        assertEquals(ProjectLanguage.Unknown, detector.detectFromFileExtensions(listOf("README.md")))
    }
}