package org.jetbrains.research.benchmark.assistant.vcs.repository.metadata

import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService

/**
 * A [ProjectMetadataProvider] that only detects a project's ecosystem by the presence of its
 * dependency manifests. It performs no native build-file parsing, so it neither resolves a version
 * nor supports parent-dependency lookups.
 *
 * Used for ecosystems whose dependencies are matched by scanning manifest contents with regexes
 * (see the repository-search presets), e.g. Python, C#, Node, Go, Ruby and PHP.
 */
internal class SimpleProjectMetadataProvider(
    repoService: RepoService,
    override val buildSystemCandidateFiles: List<String>,
    override val maxDepthLimit: Int = 2,
) : ProjectMetadataProvider(repoService) {

    override fun getVersion(): String? = null

    override fun hasParentDependency(dependency: String): Boolean =
        throw UnsupportedOperationException("Parent dependency searching not supported for this build system.")
}
