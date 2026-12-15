package org.jetbrains.research.benchmark.assistant.util

import kotlin.text.substringAfterLast

internal enum class ProjectLanguage {
    Unknown,
    Kotlin,
    Java,
    C,
    CPP,
    CSharp,
    Go,
    Swift,
    Rust,
    Scala;

    companion object {
        private val byExtension = mapOf(
            "kt" to Kotlin,
            "kts" to Kotlin,
            "java" to Java,
            "c" to C,
            "h" to C,
            "cc" to CPP,
            "cpp" to CPP,
            "cxx" to CPP,
            "hh" to CPP,
            "hpp" to CPP,
            "hxx" to CPP,
            "cs" to CSharp,
            "go" to Go,
            "swift" to Swift,
            "rs" to Rust,
            "scala" to Scala,
            "sc" to Scala,
        )

        fun fromExtension(extension: String): ProjectLanguage = byExtension[extension.lowercase()] ?: Unknown
    }
}

internal class ProjectLanguageDetector {
    fun detectFromFileExtensions(filePaths: List<String>): ProjectLanguage {
        if (filePaths.isEmpty()) return ProjectLanguage.Unknown
        val fileExtensions = filePaths.map { it.substringAfterLast('.', "") }
        val mainFileExtension = fileExtensions.groupingBy { it }.eachCount().maxBy { it.value }.key
        return ProjectLanguage.fromExtension(mainFileExtension)
    }

    companion object {
        val COMPILABLE_LANGUAGES = setOf(
            ProjectLanguage.Kotlin,
            ProjectLanguage.Java,
            ProjectLanguage.C,
            ProjectLanguage.CPP,
            ProjectLanguage.CSharp,
            ProjectLanguage.Go,
            ProjectLanguage.Swift,
            ProjectLanguage.Rust,
            ProjectLanguage.Scala,
        )
    }
}