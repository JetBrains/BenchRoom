package org.jetbrains.research.benchmark.assistant.artifacts

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.*
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests for GitArtifactManager.
 * 
 * Note: These tests are fully isolated using JUnit's @TempDir.
 * All test operations occur in a temporary directory that is automatically
 * cleaned up after each test. No real project artifacts are affected.
 */
class GitArtifactManagerTest {

    @TempDir
    lateinit var tempDir: Path

    private lateinit var projectRoot: Path
    private lateinit var artifactsRoot: Path
    private lateinit var datasetPath: Path
    private lateinit var gitArtifactManager: GitArtifactManager
    private lateinit var datasetFile: Path

    @BeforeEach
    fun setup() {
        // All tests run in an isolated temporary directory
        projectRoot = tempDir.resolve("project")
        projectRoot.createDirectories()

        // Initialize a git repository
        executeGitCommand("git", "init")
        executeGitCommand("git", "config", "user.email", "test@example.com")
        executeGitCommand("git", "config", "user.name", "Test User")

        // Create an initial commit
        val readmeFile = projectRoot.resolve("README.md")
        readmeFile.writeText("# Test Project")
        executeGitCommand("git", "add", "README.md")
        executeGitCommand("git", "commit", "-m", "Initial commit")

        artifactsRoot = projectRoot.resolve("artifacts")
        datasetPath = projectRoot.resolve("dataset")
        datasetFile = datasetPath.resolve("data.json")

        gitArtifactManager = GitArtifactManager(projectRoot, datasetPath, artifactsRoot)
    }

    @AfterEach
    fun cleanup() {
        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun `pushArtifacts should copy artifacts to git-tracked structure and commit`() = runTest {
        // Arrange
        val tag = "test-tag"
        val cacheDir = projectRoot.resolve("build/cache")
        val memoryDir = projectRoot.resolve("memory")

        cacheDir.createDirectories()
        memoryDir.createDirectories()
        datasetPath.createDirectories()

        cacheDir.resolve("cache-file.txt").writeText("cache content")
        memoryDir.resolve("memory-file.txt").writeText("memory content")
        datasetFile.writeText("dataset content")

        // Act
        gitArtifactManager.pushArtifacts(tag, "Test push")

        // Assert
        val tagDir = artifactsRoot.resolve(tag)
        assertTrue(tagDir.exists(), "Tag directory should exist")
        assertTrue(tagDir.resolve("cache/cache-file.txt").exists(), "Cache artifact should be copied")
        assertTrue(tagDir.resolve("memory/memory-file.txt").exists(), "Memory artifact should be copied")
        assertTrue(tagDir.resolve("dataset/data.json").exists(), "Dataset artifact should be copied")

        assertEquals("cache content", tagDir.resolve("cache/cache-file.txt").readText())
        assertEquals("memory content", tagDir.resolve("memory/memory-file.txt").readText())
        assertEquals("dataset content", tagDir.resolve("dataset/data.json").readText())

        // Verify the git commit was created
        val logResult = executeGitCommand("git", "log", "--oneline", "-1")
        assertTrue(logResult.contains("Test push"), "Commit message should match")
    }

    @Test
    fun `pushArtifacts should create metadata file`() = runTest {
        // Arrange
        val tag = "test-tag"
        val cacheDir = projectRoot.resolve("build/cache")
        cacheDir.createDirectories()
        cacheDir.resolve("test.txt").writeText("test")

        // Act
        gitArtifactManager.pushArtifacts(tag, "Test push with metadata")

        // Assert
        val metadataFile = artifactsRoot.resolve(tag).resolve(".metadata.txt")
        assertTrue(metadataFile.exists(), "Metadata file should exist")

        val content = metadataFile.readText()
        assertTrue(content.contains("Last push:"), "Metadata should contain timestamp")
        assertTrue(content.contains("Message: Test push with metadata"), "Metadata should contain message")
    }

    @Test
    fun `pushArtifacts should handle missing local directories gracefully`() = runTest {
        // Arrange
        val tag = "test-tag"
        // Don't create any artifact directories

        // Act & Assert - should not throw exception
        gitArtifactManager.pushArtifacts(tag, "Push without artifacts")

        // Verify no commit was made (only the initial commit exists)
        val logResult = executeGitCommand("git", "log", "--oneline")
        val commitCount = logResult.lines().filter { it.isNotBlank() }.size
        assertEquals(1, commitCount, "Should only have initial commit")
    }

    @Test
    fun `pullArtifacts should copy artifacts from git structure to local paths`() = runTest {
        // Arrange
        val tag = "test-tag"

        // Create artifacts in a git-tracked structure
        val tagDir = artifactsRoot.resolve(tag)
        tagDir.resolve("cache").createDirectories()
        tagDir.resolve("memory").createDirectories()
        tagDir.resolve("dataset").createDirectories()

        tagDir.resolve("cache/pulled-cache.txt").writeText("pulled cache")
        tagDir.resolve("memory/pulled-memory.txt").writeText("pulled memory")
        tagDir.resolve("dataset/data.json").writeText("pulled dataset")

        // Commit these files to git
        executeGitCommand("git", "add", "artifacts")
        executeGitCommand("git", "commit", "-m", "Add artifacts for pull test")

        // Act
        gitArtifactManager.pullArtifacts(tag)

        // Assert
        val cacheDir = projectRoot.resolve("build/cache")
        val memoryDir = projectRoot.resolve("memory")

        assertTrue(cacheDir.resolve("pulled-cache.txt").exists(), "Cache file should be pulled")
        assertTrue(memoryDir.resolve("pulled-memory.txt").exists(), "Memory file should be pulled")
        assertTrue(datasetFile.exists(), "Dataset file should be pulled")

        assertEquals("pulled cache", cacheDir.resolve("pulled-cache.txt").readText())
        assertEquals("pulled memory", memoryDir.resolve("pulled-memory.txt").readText())
        assertEquals("pulled dataset", datasetFile.readText())
    }

    @Test
    fun `pullArtifacts should handle missing remote directories gracefully`() = runTest {
        // Arrange
        val tag = "nonexistent-tag"

        // Act & Assert - should not throw exception
        gitArtifactManager.pullArtifacts(tag)

        // Verify no local artifacts were created
        assertFalse(projectRoot.resolve("build/cache").exists(), "Cache dir should not exist")
        assertFalse(projectRoot.resolve("memory").exists(), "Memory dir should not exist")
    }

    @Test
    fun `pushArtifacts should update existing artifacts`() = runTest {
        // Arrange
        val tag = "test-tag"
        val cacheDir = projectRoot.resolve("build/cache")
        cacheDir.createDirectories()

        // First push
        cacheDir.resolve("file.txt").writeText("version 1")
        gitArtifactManager.pushArtifacts(tag, "First push")

        // Update artifact
        cacheDir.resolve("file.txt").writeText("version 2")

        // Act - Second push
        gitArtifactManager.pushArtifacts(tag, "Second push")

        // Assert
        val artifactFile = artifactsRoot.resolve(tag).resolve("cache/file.txt")
        assertTrue(artifactFile.exists())
        assertEquals("version 2", artifactFile.readText(), "Artifact should be updated")

        // Verify second commit was created
        val logResult = executeGitCommand("git", "log", "--oneline")
        val commitCount = logResult.lines().filter { it.isNotBlank() }.size
        assertEquals(3, commitCount, "Should have initial commit + 2 artifact commits")
    }

    @Test
    fun `pushArtifacts with no changes should not create commit`() = runTest {
        // Arrange
        val tag = "test-tag"
        val cacheDir = projectRoot.resolve("build/cache")
        cacheDir.createDirectories()
        cacheDir.resolve("file.txt").writeText("content")

        // First push without a message (no metadata file)
        gitArtifactManager.pushArtifacts(tag, null)

        // Act - Push again without changes and without a message
        gitArtifactManager.pushArtifacts(tag, null)

        // Assert - Should still have only 2 commits (initial + first push)
        val logResult = executeGitCommand("git", "log", "--oneline")
        val commitCount = logResult.lines().filter { it.isNotBlank() }.size
        assertEquals(2, commitCount, "Should not create duplicate commit")
    }

    private fun executeGitCommand(vararg command: String): String {
        val process = ProcessBuilder(*command)
            .directory(projectRoot.toFile())
            .redirectErrorStream(true)
            .start()

        val output = process.inputStream.bufferedReader().readText()
        process.waitFor()
        return output
    }
}
