package org.jetbrains.research.benchmark.assistant.common.harbor

import java.util.concurrent.ConcurrentHashMap

internal object HarborTemplateRenderer {

    // `$$` is a literal `$`, so a template can write bash's own `${...}` without it being substituted.
    private val PLACEHOLDER_OR_ESCAPE = Regex("""\$\$|\$\{([A-Z_][A-Z0-9_]*)\}""")

    private val templates = ConcurrentHashMap<String, String>()

    fun renderBash(templateName: String, variables: Map<String, Any> = emptyMap()): String {
        val resolved = variables.mapValues { (_, v) ->
            when (v) {
                is String -> v
                is List<*> -> v.joinToString(" ") { quoteBash(it.toString()) }
                else -> v.toString()
            }
        }
        return render(templateName, resolved)
    }

    fun renderToml(templateName: String, variables: Map<String, Any?> = emptyMap()): String {
        val resolved = variables.mapValues { (_, v) ->
            when (v) {
                is String -> v
                is Set<*> -> formatTomlTagList(v)
                null -> formatTomlTagList(null)
                else -> v.toString()
            }
        }
        return render(templateName, resolved)
    }

    private fun loadTemplate(name: String): String = templates.getOrPut(name) {
        HarborTemplateRenderer::class.java.getResourceAsStream("/harbor/$name")
            ?.bufferedReader()
            ?.use { it.readText() }
            ?: error("Harbor template not found: $name")
    }

    // One pass over the template, so a value that itself contains `${NAME}` or `$$` (a test command
    // reading an environment variable) is written as it is instead of being taken for a placeholder.
    private fun render(templateName: String, variables: Map<String, String>): String =
        PLACEHOLDER_OR_ESCAPE.replace(loadTemplate(templateName)) { match ->
            val name = match.groups[1]?.value ?: return@replace "$"
            variables[name] ?: error("Unresolved placeholder in Harbor template $templateName: ${match.value}")
        }

    private fun quoteBash(value: String): String {
        val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
        return "\"$escaped\""
    }

    private fun formatTomlTagList(tags: Set<*>?): String {
        if (tags.isNullOrEmpty()) return "[]"
        return "[" + tags.joinToString(", ") {
            "\"" + it.toString().replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        } + "]"
    }
}
