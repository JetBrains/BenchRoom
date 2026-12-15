package org.jetbrains.research.benchmark.assistant.vcs.repository.metadata

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.jetbrains.research.benchmark.assistant.vcs.repository.matchesAllGroups
import org.jetbrains.research.benchmark.assistant.vcs.repository.pathDepth
import org.jetbrains.research.benchmark.assistant.vcs.search.filters.FileContentMatchesFilter

internal val allProviderFactories: List<(RepoService) -> ProjectMetadataProvider> = listOf(
    { repoService -> MavenProjectMetadataProvider(repoService) },
    { repoService -> GradleProjectMetadataProvider(repoService) },
    { repoService -> SimpleProjectMetadataProvider(repoService, PYTHON_MANIFESTS) },
    { repoService -> SimpleProjectMetadataProvider(repoService, CSHARP_MANIFESTS) },
    { repoService -> SimpleProjectMetadataProvider(repoService, NODE_MANIFESTS) },
    { repoService -> SimpleProjectMetadataProvider(repoService, GO_MANIFESTS) },
    { repoService -> SimpleProjectMetadataProvider(repoService, RUBY_MANIFESTS) },
    { repoService -> SimpleProjectMetadataProvider(repoService, PHP_MANIFESTS) },
)

internal abstract class ProjectMetadataProvider(
    private val repoService: RepoService,
    protected open val maxDepthLimit: Int = 1
) {
    abstract val buildSystemCandidateFiles: List<String>
    val detectedBuildSystemFiles: MutableMap<String, String> = mutableMapOf()


    /**
     * Retrieves the version of the project as specified within the build system files.
     *
     * @return The project version specified in the build system files, or null if the version cannot be determined.
     */
    abstract fun getVersion(): String?

    /**
     * Determines whether the project declares the specified [dependency].
     *
     * The default implementation searches the detected manifest contents for [dependency] as a
     * regex — the same content-matching logic used by the file-content repository filter, so it is
     * language-agnostic. Providers whose build system warrants structured parsing (e.g. Maven)
     * override this.
     *
     * @param dependency The dependency to look for; the accepted format depends on the build system
     * (e.g. groupId:artifactId for Maven, but just the package name for pip).
     * @return True if the given dependency is found in the project, false otherwise.
     */
    open fun hasDependency(dependency: String): Boolean {
        val content = detectedBuildSystemFiles.values.joinToString("\n")
        return content.matchesAllGroups(
            requiredGroups = listOf(FileContentMatchesFilter.Group(Regex(dependency))),
        )
    }

    /**
     * Determines whether the project has the specified parent dependency. A parent dependency is a link to a build
     * file, of which all dependencies are inherited.
     *
     * This is a build-system-specific structural concept (currently only Maven's `<parent>`); providers whose
     * build system has no such notion throw [UnsupportedOperationException].
     *
     * @param dependency The name of the dependency to check, in the build system's standard format
     * (e.g. groupId:artifactId for Maven).
     * @return True if the given parent dependency is found in the project, false otherwise.
     */
    abstract fun hasParentDependency(dependency: String): Boolean

    /**
     * Determines if any build system candidate files are present and contain content
     * within the specified set of project files from a GitHub repository at a given commit.
     *
     * @param owner The username or organization name that owns the GitHub repository.
     * @param name The name of the GitHub repository.
     * @param commitSha The SHA of the commit to check for the existence of build system files.
     * @param projectPaths A set of file paths representing the project structure in the repository.
     * @return True if at least one build system candidate file is found with content, false otherwise.
     */
    suspend fun matches(
        owner: String,
        name: String,
        commitSha: String,
        projectPaths: Set<String>,
    ): Boolean {
        val matchingFiles = projectPaths.filter { projectPathMatches(projectPath = it, maxDepthLimit) }
        logger.debug { ("Found ${matchingFiles.size} matching build files for repo $owner/$name") }

        detectedBuildSystemFiles.putAll(repoService.readFiles(owner, name, commitSha, matchingFiles))

        return detectedBuildSystemFiles.isNotEmpty()
    }

    private fun projectPathMatches(projectPath: String, maxDepthLimit: Int): Boolean {
        // we may have files in other depth, which should be included regardless of maxDepthLimit
        // if we are looking for them specifically, e.g., gradle/libs.versions.toml
        if (buildSystemCandidateFiles.contains(projectPath)) return true

        val fileIsWithinDepthLimit = projectPath.pathDepth() <= maxDepthLimit
        val isBuildFile = buildSystemCandidateFiles.any { projectPath.endsWith(it) }
        return fileIsWithinDepthLimit && isBuildFile
    }

    companion object {
        val logger = LoggerFactory.create(ProjectMetadataProvider::class)
    }
}

/**
 * Finds a matching [ProjectMetadataProvider] for the given repository and commit details.
 *
 * This method iterates through a list of provider factory functions to find a provider
 * that matches the specified repository owner, name, commit SHA, and optional project paths.
 * If a match is found, the provider is cached for future use and returned. If no match
 * is found, the method returns `null`.
 *
 * @param owner The username or organization name that owns the GitHub repository.
 * @param name The name of the GitHub repository.
 * @param commitSha The SHA of the commit to check for matching providers.
 * @param providerFactories A list of factory functions to create [ProjectMetadataProvider] instances.
 *                          Defaults to [allProviderFactories].
 * @return A [ProjectMetadataProvider] instance that matches the specified repository and commit details,
 *         or `null` if no match is found.
 */
internal suspend fun findMatchingProjectMetadataProvider(
    owner: String,
    name: String,
    commitSha: String,
    providerFactories: List<(RepoService) -> ProjectMetadataProvider> = allProviderFactories,
    repoService: RepoService,
): ProjectMetadataProvider? {

    val finalProjectPaths = repoService.getPathsRecursively(
        repoOwner = owner,
        repoName = name,
        sha = commitSha,
    )

    for (factory in providerFactories) {
        val provider = factory(repoService)
        if (provider.matches(owner, name, commitSha, finalProjectPaths)) {
            return provider
        }
    }
    return null
}
