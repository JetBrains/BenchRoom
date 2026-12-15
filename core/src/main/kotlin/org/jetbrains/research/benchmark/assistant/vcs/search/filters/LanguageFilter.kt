package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter

class LanguageFilter(
    val language: String,
    val repoService: RepoService,
) : RepositoryFilter() {

    /** Null for a blank language, which would otherwise put a bare `language:` into the query. */
    override fun getGraphQLFilter(): Pair<String, String>? {
        if (language.isBlank()) return null
        return Pair("language", language)
    }

    override suspend fun validate(item: Repository): Boolean {
        if (repoService.supportsGraphQL) return true

        return validateWithoutGraphQL(item)
    }

    private suspend fun validateWithoutGraphQL(repo: Repository): Boolean {
        val pattern = getPattern(language)

        if (pattern.isBlank()) { // If unknown language, don't filter out
            logger.warning { "Language $language is not supported" }
            return true
        }

        return repoService.findFilesMatchingPattern(repo, pattern).isNotEmpty()
    }

    /**
     * Returns file extension pattern with leading '*' for the given language name.
     * Example: "Java" -> "*.java"
     */
    private fun getPattern(language: String): String {
        val key = language.trim().lowercase()
        val map = mapOf(
            // JVM / Mobile
            "java" to "*.java",
            "kotlin" to "*.kt",
            "groovy" to "*.groovy",
            "scala" to "*.scala",
            "swift" to "*.swift",
            "dart" to "*.dart",

            // Web
            "javascript" to "*.js",
            "typescript" to "*.ts",
            "jsx" to "*.jsx",
            "tsx" to "*.tsx",
            "html" to "*.html",
            "css" to "*.css",

            // Systems / General
            "c" to "*.c",
            "c++" to "*.cpp",
            "cpp" to "*.cpp",
            "c#" to "*.cs",
            "cs" to "*.cs",
            "go" to "*.go",
            "rust" to "*.rs",
            "python" to "*.py",
            "ruby" to "*.rb",
            "php" to "*.php",
            "haskell" to "*.hs",
            "elixir" to "*.ex",
            "clojure" to "*.clj",
            "r" to "*.r",
            "julia" to "*.jl",
            "perl" to "*.pl",
            "bash" to "*.sh",
            "shell" to "*.sh",
            "powershell" to "*.ps1",

            // Data / Config
            "sql" to "*.sql",
            "xml" to "*.xml",
            "json" to "*.json",
            "yaml" to "*.yml",
            "yml" to "*.yml",
            "toml" to "*.toml",
            "ini" to "*.ini",

            // Apple specific (note: .m overlaps MATLAB)
            "objective-c" to "*.m",
            "objective-c++" to "*.mm",
        )

        return map[key] ?: ""
    }
}