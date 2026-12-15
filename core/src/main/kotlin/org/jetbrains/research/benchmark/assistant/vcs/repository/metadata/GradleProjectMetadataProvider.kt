package org.jetbrains.research.benchmark.assistant.vcs.repository.metadata

import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService

internal class GradleProjectMetadataProvider(
    repoService: RepoService,
    override val maxDepthLimit: Int = 1
) : ProjectMetadataProvider(repoService) {

    override val buildSystemCandidateFiles = GRADLE_MANIFESTS


    /**
     * Retrieves the version of the project by analyzing Gradle-related build system files.
     *
     * Attempts to extract version information from `gradle.properties`, `build.gradle`, or equivalent files.
     * It looks for property assignments such as `version = "X.Y.Z"` or references
     * to properties within these files. If no version can be determined, returns null.
     *
     * @return The version of the project as a `String`, or null if the version cannot be determined.
     */
    override fun getVersion(): String? {
        val simpleAssignment = Regex("""version\s*=\s*([A-Za-z_][A-Za-z0-9_]*)""")

        // Try to extract 'version' or 'VERSION_NAME' from gradle.properties
        val gradleProps = detectedBuildSystemFiles["gradle.properties"]
        val propsToTry = listOf("version", "VERSION_NAME")
        for (prop in propsToTry) {
            extractProperty(gradleProps, prop)?.let { return it }
        }

        // Try build.gradle files
        val buildFiles = listOf("build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts")
        for (file in buildFiles) {
            val content = detectedBuildSystemFiles[file] ?: continue

            // Try to extract direct string assignment (old logic)
            extractGradleVersion(content)?.let { return it }

            // Try to extract reference to a property
            simpleAssignment.find(content)?.groupValues?.getOrNull(1)?.let { referencedProperty ->
                // Try to look up the referenced property in gradle.properties
                extractProperty(gradleProps, referencedProperty)?.let { return it }
            }
        }

        return null
    }

    /**
     * Extracts the value of a specific property from a properties file content.
     *
     * Searches for a property assignment in the format `propertyName = value` within the given file content,
     * ignoring case and treating it as multiline input.
     *
     * @param propertiesFile The contents of the properties file as a string, or null if the file is not available.
     * @param propertyName The name of the property whose value needs to be extracted.
     * @return The value of the specified property if found, or null if the property is not found or the input file is null/blank.
     */
    private fun extractProperty(propertiesFile: String?, propertyName: String): String? {
        if (propertiesFile.isNullOrBlank()) return null
        val regex = Regex(
            """^${Regex.escape(propertyName)}\s*=\s*([^\s#]+)""",
            setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE)
        )
        return regex.find(propertiesFile)?.groupValues?.get(1)?.trim()
    }


    /**
     * Extracts the version information from the provided Gradle file content.
     *
     * This function attempts to locate and return the value assigned to a `version`
     * property in the given Gradle configuration file content. The `version` value is
     * expected to be defined in a recognizable format using `version = "value"` or
     * equivalent syntax.
     *
     * @param gradleFile The contents of a Gradle configuration file as a string, or null if no content is available.
     * @return The extracted version as a string if found, or null if the version cannot be determined.
     */
    private fun extractGradleVersion(gradleFile: String?): String? {
        if (gradleFile.isNullOrBlank()) return null
        val versionRegex = Regex("""^\s*version\s*=\s*["']?([^"'\s]+)["']?""", RegexOption.MULTILINE)
        val match = versionRegex.find(gradleFile)
        return match?.groupValues?.get(1)?.trim()
    }

    override fun hasParentDependency(dependency: String): Boolean {
        throw UnsupportedOperationException("Parent dependency searching not supported for gradle.")
    }
}