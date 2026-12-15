package org.jetbrains.research.benchmark.assistant.artifacts

import java.nio.file.Path

/**
 * Interface for managing artifacts (cache, dataset, memory directories).
 * Implementations can save artifacts to different storage backends (filesystem, S3, etc.).
 */
interface ArtifactManager {
    /**
     * List of artifact directories to manage (cache, dataset, memory).
     */
    val artifactDirs: List<ArtifactDirectory>

    /**
     * Pulls artifacts from the storage backend to the local project.
     *
     * @param tag The tag identifying the artifact set (e.g., "github-openai-kotlin")
     */
    suspend fun pullArtifacts(tag: String)

    /**
     * Pushes artifacts from the local project to the storage backend.
     *
     * @param tag The tag identifying the artifact set (e.g., "github-openai-kotlin")
     * @param message Optional message describing the artifact push
     */
    suspend fun pushArtifacts(tag: String, message: String? = null)
}

/**
 * Represents an artifact directory with its local and remote paths.
 */
data class ArtifactDirectory(
    val name: String,
    val localPath: Path
)
