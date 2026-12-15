package org.jetbrains.research.benchmark.assistant.artifacts

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.*

/**
 * Filesystem-based implementation of ArtifactManager for testing and local development.
 *
 * Artifacts are organized in a directory structure:
 * <artifactsRoot>
 *   ├── <tag1>
 *   │   ├── cache/
 *   │   ├── dataset/
 *   │   └── memory/
 *   ├── <tag2>
 *   │   ├── cache/
 *   │   ├── dataset/
 *   │   └── memory/
 *   ...
 */
class FileSystemArtifactManager(
    private val artifactsRoot: Path,
    datasetPath: Path
) : ArtifactManager {
    private val logger = LoggerFactory.create(FileSystemArtifactManager::class)

    override val artifactDirs: List<ArtifactDirectory> = listOf(
        ArtifactDirectory("cache", Path.of("build/cache")),
        ArtifactDirectory("dataset", datasetPath),
        ArtifactDirectory("memory", Path.of("memory"))
    )

    init {
        artifactsRoot.createDirectories()
        logger.info { "FileSystemArtifactManager initialized with root: $artifactsRoot" }
    }

    override suspend fun pullArtifacts(tag: String) = withContext(Dispatchers.IO) {
        logger.info { "Pulling artifacts for tag: $tag" }

        val tagDir = artifactsRoot.resolve(tag)
        if (!tagDir.exists()) {
            logger.info { "No artifacts found for tag: $tag at $tagDir" }
            return@withContext
        }

        for (artifactDir in artifactDirs) {
            val remotePath = tagDir.resolve(artifactDir.name)
            val localPath = artifactDir.localPath

            if (!remotePath.exists()) {
                logger.debug { "Remote artifact directory does not exist: $remotePath" }
                continue
            }

            try {
                logger.info { "Pulling ${artifactDir.name} from $remotePath to $localPath" }
                localPath.parent?.createDirectories()
                copyRecursively(remotePath, localPath)
                logger.info { "Successfully pulled ${artifactDir.name}" }
            } catch (e: Exception) {
                logger.warning { "Failed to pull ${artifactDir.name}: ${e.message}" }
            }
        }
    }

    override suspend fun pushArtifacts(
        tag: String,
        message: String?
    ) = withContext(Dispatchers.IO) {
        logger.info { "Pushing artifacts for tag: $tag${message?.let { " - $it" } ?: ""}" }

        val tagDir = artifactsRoot.resolve(tag)
        tagDir.createDirectories()

        for (artifactDir in artifactDirs) {
            val localPath = artifactDir.localPath
            val remotePath = tagDir.resolve(artifactDir.name)

            if (!localPath.exists()) {
                logger.debug { "Local artifact directory does not exist: $localPath" }
                continue
            }

            try {
                logger.info { "Pushing ${artifactDir.name} from $localPath to $remotePath" }
                remotePath.parent?.createDirectories()
                copyRecursively(localPath, remotePath)
                logger.info { "Successfully pushed ${artifactDir.name}" }
            } catch (e: Exception) {
                logger.warning { "Failed to push ${artifactDir.name}: ${e.message}" }
            }
        }

        // Write metadata file with push information
        if (message != null) {
            try {
                val metadataFile = tagDir.resolve(".metadata.txt")
                val timestamp = java.time.Instant.now().toString()
                val content = "Last push: $timestamp\nMessage: $message\n"
                metadataFile.writeText(content)
            } catch (e: Exception) {
                logger.debug { "Failed to write metadata: ${e.message}" }
            }
        }
    }

    /**
     * Copies a directory recursively, replacing existing files.
     */
    private fun copyRecursively(source: Path, target: Path) {
        if (source.isDirectory()) {
            target.createDirectories()
            source.listDirectoryEntries().forEach { child ->
                copyRecursively(child, target.resolve(child.name))
            }
        } else {
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
