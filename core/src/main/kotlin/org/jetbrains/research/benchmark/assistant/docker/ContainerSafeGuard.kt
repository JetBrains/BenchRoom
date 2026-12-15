package org.jetbrains.research.benchmark.assistant.docker

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import org.jetbrains.research.benchmark.assistant.tools.CommandResult
import java.security.MessageDigest

internal data class ProtectedFileBaseline(
    val relativePath: String,
    val sha256: String,
    val backupContent: String
)

internal data class ProtectedFileViolation(
    val relativePath: String,
    val expectedSha256: String,
    val actualSha256: String?
)

/**
 * Guards container integrity between trusted and agent-issued commands.
 *
 * After each trusted (non-restricted) command, records a fresh baseline of
 * protected file contents and the current git HEAD SHA.
 *
 * After each agent (restricted) command, verifies that neither the protected
 * files nor the git HEAD have been tampered with, and reverts any violations.
 *
 * @param restrictedFiles relative paths of files that must not be modified by the agent
 */
internal class ContainerSafeGuard(
    private val container: DockerContainer,
    private val restrictedFiles: Set<String>
) {
    private val logger = LoggerFactory.create(ContainerSafeGuard::class)
    private var containerBaselines = mutableSetOf<ProtectedFileBaseline>()
    /**
     * Tracks the state of baseline operations for container safeguard activities.
     *
     * This boolean flag is used to indicate whether a baseline operation
     * (such as baseline creation, verification, or restoration) is currently
     * in progress. It ensures that concurrent operations on the container
     * baseline are avoided, maintaining thread safety and consistency.
     *
     * The value is `true` when a baseline operation is underway, and `false`
     * otherwise. It is managed atomically to support safe updates in a
     * multi-threaded environment.
     */
    private val baselineOperationInProgress = java.util.concurrent.atomic.AtomicBoolean(false)

    fun isForbiddenCommand(command: String): Boolean =
        command.split("&&", ";", "|", "\n").any { it.trim().startsWith("git ") }

    suspend fun checkAndRestore(): String? {
        if (baselineOperationInProgress.getAndSet(true)) return null
        return try {
            checkForTampering()
        } finally {
            baselineOperationInProgress.set(false)
        }
    }

    private suspend fun checkForTampering(): String? {
        val violations = container.verifyAndRestoreProtectedFiles()
        if (violations.isEmpty()) return null
        val paths = violations.map { it.relativePath }
        logger.warning { "✋🏻 Protected files were tampered with and reverted: $paths" }
        return "\n⚠️ Protected files were tampered with and reverted: $paths"
    }

    suspend fun refreshBaseline() {
        containerBaselines = container.createProtectedFilesBaseline()
    }

    private suspend fun DockerContainer.readFile(absPath: String): String? {
        val result = this.runWithoutRecord("cat ${shQuote(absPath)}", silent = true)
        if (result.status != CommandResult.ExecutionStatus.Completed) return null
        return result.output
    }

    private suspend fun DockerContainer.writeFile(absPath: String, content: String) {
        this.runWithoutRecord("printf '%s' ${shQuote(content)} > ${shQuote(absPath)}", silent = true)
    }

    /**
     * Creates a baseline snapshot of protected files in the container.
     *
     * The baseline includes the relative path, SHA-256 checksum, and Base64-encoded
     * backup content of each file listed in the `restrictedFiles`. The absolute path
     * of each file is determined based on the working directory of the container's
     * base image combined with the relative path of the file. Files that cannot be
     * read or do not exist are excluded from the baseline.
     *
     * @return A list of [ProtectedFileBaseline] objects representing the protected
     * files and their metadata. Each baseline includes the relative path of the file,
     * its SHA-256 checksum, and its Base64-encoded backup content. If no files could
     * be added to the baseline, an empty list is returned.
     */
    private suspend fun DockerContainer.createProtectedFilesBaseline(): MutableSet<ProtectedFileBaseline> {
        val workDir = baseImage.getWorkingDirectory().trimEnd('/')
        return restrictedFiles.mapNotNull { relativePath ->
            val absPath = "$workDir/${relativePath.removePrefix("/")}"
            val content = this.readFile(absPath) ?: return@mapNotNull null
            ProtectedFileBaseline(
                relativePath = relativePath,
                sha256 = sha256Hex(content),
                backupContent = content
            )
        }.toMutableSet()
    }

    /**
     * Verifies the integrity of protected files in the container and restores them to their baseline content if tampered with.
     *
     * The method compares the current SHA-256 checksum of each protected file with the expected checksum in the baseline.
     * If a file's checksum does not match, it is restored using the Base64-encoded backup content stored in the baseline.
     * Each detected violation is recorded, including the file's relative path, expected checksum, and actual checksum (if available).
     *
     * @return A list of [ProtectedFileViolation] objects representing the files that were tampered with. If no violations are found, returns an empty list.
     */
    private suspend fun DockerContainer.verifyAndRestoreProtectedFiles(): List<ProtectedFileViolation> {
        val workDir = baseImage.getWorkingDirectory().trimEnd('/')
        val violations = mutableListOf<ProtectedFileViolation>()
        for (entry in containerBaselines) {
            val absPath = "$workDir/${entry.relativePath.removePrefix("/")}"
            val currentContent = this.readFile(absPath)
            val currentSha256 = currentContent?.let { sha256Hex(it) }
            if (currentSha256 != entry.sha256) {
                this.writeFile(absPath, entry.backupContent)
                violations += ProtectedFileViolation(
                    relativePath = entry.relativePath,
                    expectedSha256 = entry.sha256,
                    actualSha256 = currentSha256
                )
            }
        }
        return violations
    }

    private fun sha256Hex(content: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(content.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }
}
