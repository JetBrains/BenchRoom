package org.jetbrains.research.benchmark.assistant.artifacts

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.*

/**
 * Git-based implementation of ArtifactManager that commits and pushes artifacts to the current branch.
 *
 * Artifacts are organized in a git-tracked directory structure:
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
class GitArtifactManager(
    private val projectRoot: Path,
    datasetPath: Path,
    private val artifactsRoot: Path = projectRoot.resolve("artifacts")
) : ArtifactManager {
    private val logger = LoggerFactory.create(GitArtifactManager::class)

    override val artifactDirs: List<ArtifactDirectory> = listOf(
        ArtifactDirectory("cache", projectRoot.resolve("build/cache")),
        ArtifactDirectory("dataset", datasetPath),
        ArtifactDirectory("memory", projectRoot.resolve("memory"))
    )

    init {
        logger.info { "GitArtifactManager initialized with project root: $projectRoot, artifacts root: $artifactsRoot" }
    }

    override suspend fun pullArtifacts(tag: String) {
        logger.info { "Pulling artifacts for tag: $tag from git" }

        try {
            // Check if we're in a git repository
            val gitDir = projectRoot.resolve(".git")
            if (!gitDir.exists()) {
                logger.warning { "Not a git repository: $projectRoot" }
                return
            }

            // Try to pull latest changes from remote (ignore error if no remote configured)
            val pullResult = TerminalCommandRunner.runCommand("git", "pull", "--rebase", workingDir = projectRoot)
            if (pullResult.exitCode == 0) {
                logger.info { "Successfully pulled latest changes from git" }
            } else {
                logger.debug { "Could not pull from remote (may not be configured): ${pullResult.output}" }
            }

            // Copy artifacts from a git-tracked structure to local paths
            val tagDir = artifactsRoot.resolve(tag)
            if (!tagDir.exists()) {
                logger.info { "No artifacts found for tag: $tag at $tagDir" }
                return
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
        } catch (e: Exception) {
            logger.warning { "Failed to pull artifacts: ${e.message}" }
        }
    }

    override suspend fun pushArtifacts(
        tag: String,
        message: String?
    ) {
        logger.info { "Pushing artifacts for tag: $tag to git${message?.let { " - $it" } ?: ""}" }

        try {
            // Check if we're in a git repository
            val gitDir = projectRoot.resolve(".git")
            if (!gitDir.exists()) {
                logger.warning { "Not a git repository: $projectRoot" }
                return
            }

            // Copy artifacts from local paths to a git-tracked structure
            val tagDir = artifactsRoot.resolve(tag)
            var hasAnyArtifacts = false

            for (artifactDir in artifactDirs) {
                val localPath = artifactDir.localPath
                val remotePath = tagDir.resolve(artifactDir.name)

                if (!localPath.exists()) {
                    logger.debug { "Local artifact directory does not exist: $localPath" }
                    continue
                }

                hasAnyArtifacts = true
                try {
                    logger.info { "Pushing ${artifactDir.name} from $localPath to $remotePath" }
                    tagDir.createDirectories()
                    remotePath.parent?.createDirectories()
                    copyRecursively(localPath, remotePath)
                    logger.info { "Successfully copied ${artifactDir.name} to git-tracked structure" }
                } catch (e: Exception) {
                    logger.warning { "Failed to push ${artifactDir.name}: ${e.message}" }
                }
            }

            // If no artifacts exist, don't create a commit
            if (!hasAnyArtifacts) {
                logger.info { "No artifacts to push" }
                return
            }

            // Add artifacts directory to git
            val addResult = TerminalCommandRunner.runCommand(
                "git", "add", artifactsRoot.toString(),
                workingDir = projectRoot
            )
            if (addResult.exitCode != 0) {
                logger.warning { "Failed to add artifacts to git: ${addResult.stderr}" }
                return
            }
            logger.info { "Added artifacts to git staging" }

            // Check if there are changes to commit
            val statusResult = TerminalCommandRunner.runCommand(
                "git", "status", "--porcelain",
                workingDir = projectRoot
            )
            if (statusResult.output.isBlank()) {
                logger.info { "No artifact changes to commit" }
                return
            }

            // Write a metadata file with push information (only if we have changes to commit)
            if (message != null) {
                try {
                    val metadataFile = tagDir.resolve(".metadata.txt")
                    val timestamp = java.time.Instant.now().toString()
                    val content = "Last push: $timestamp\nMessage: $message\n"
                    metadataFile.writeText(content)
                    // Re-add the metadata file
                    TerminalCommandRunner.runCommand(
                        "git", "add", metadataFile.toString(),
                        workingDir = projectRoot
                    )
                } catch (e: Exception) {
                    logger.debug { "Failed to write metadata: ${e.message}" }
                }
            }

            // Commit changes
            val commitMessage = message ?: "Push artifacts for tag: $tag"
            val commitResult = TerminalCommandRunner.runCommand(
                "git", "commit", "-m", commitMessage,
                workingDir = projectRoot
            )
            if (commitResult.exitCode != 0) {
                logger.warning { "Failed to commit artifacts: ${commitResult.stderr}" }
                return
            }
            logger.info { "Committed artifacts with message: $commitMessage" }

            try {
                val branchResult = TerminalCommandRunner.runCommand(
                    "git", "rev-parse", "--abbrev-ref", "HEAD",
                    workingDir = projectRoot
                )
                val currentBranch = branchResult.output.trim()

                val upstreamResult = TerminalCommandRunner.runCommand(
                    "git", "rev-parse", "--abbrev-ref", "--symbolic-full-name", "@{u}",
                    workingDir = projectRoot
                )

                if (branchResult.exitCode == 0 && currentBranch.isNotBlank() && upstreamResult.exitCode == 0) {
                    val upstreamRef = upstreamResult.output.trim()

                    val fetchResult = TerminalCommandRunner.runCommand(
                        "git", "fetch", "--prune",
                        workingDir = projectRoot
                    )
                    if (fetchResult.exitCode != 0) {
                        logger.warning { "Failed to fetch before rebase: ${fetchResult.stderr}" }
                    } else {
                        val rebaseResult = TerminalCommandRunner.runCommand(
                            "git", "rebase", upstreamRef,
                            workingDir = projectRoot
                        )
                        if (rebaseResult.exitCode != 0) {
                            logger.warning {
                                "Failed to rebase $currentBranch onto $upstreamRef: ${rebaseResult.stderr}"
                            }
                            logger.warning { "Skipping push to avoid pushing a potentially inconsistent history." }
                            return
                        }
                        logger.info { "Successfully rebased $currentBranch onto $upstreamRef" }
                    }
                } else {
                    logger.debug {
                        "No upstream configured for current branch; skipping pre-push rebase. " +
                                "branch='${currentBranch.ifBlank { "unknown" }}' upstreamExitCode=${upstreamResult.exitCode}"
                    }
                }
            } catch (e: Exception) {
                logger.warning { "Pre-push rebase step failed: ${e.message}" }
                logger.warning { "Skipping push to avoid pushing a potentially inconsistent history." }
                return
            }

            // Push to remote
            val pushResult = TerminalCommandRunner.runCommand(
                "git", "push",
                workingDir = projectRoot
            )
            if (pushResult.exitCode != 0) {
                logger.warning { "Failed to push to remote: ${pushResult.stderr}" }
            } else {
                logger.info { "Successfully pushed artifacts to git" }
            }
        } catch (e: Exception) {
            logger.warning { "Failed to push artifacts: ${e.message}" }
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
