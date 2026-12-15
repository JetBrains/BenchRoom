package org.jetbrains.research.benchmark.assistant.vcs.provider.github.query

internal object QueryTemplateLoader {
    /**
     * Loads the content of a GraphQL template file based on the specified template name.
     * The name of the template corresponds to a `.graphql` file located within the
     * `src/main/resources/graphql` directory.
     *
     * @param name The name of the GraphQL template file (without the `.graphql` extension) to be loaded.
     * @return The content of the specified GraphQL template file as a string.
     */
    fun loadTemplate(name: String): String {
        val stream = object {}.javaClass.classLoader.getResourceAsStream("graphql/$name.graphql")
        requireNotNull(stream) { "GraphQL file not found: $name" }
        return stream.bufferedReader().readText()
    }

    /**
     * Renders the given template by replacing placeholders with corresponding values from the variables map.
     * Placeholders in the template should follow the format `{{key}}`, where `key` corresponds to a key in the variables map.
     *
     * @param template The template string containing placeholders to be replaced.
     * @param variables A map of keys and their respective values to replace the placeholders in the template.
     * @return A string where all placeholders in the template have been replaced with their corresponding values.
     */
    fun renderTemplate(template: String, variables: Map<String, String>): String {
        return variables.entries.fold(template) { acc, (key, value) ->
            acc.replace("{{${key}}}", value)
        }
    }
}
