package org.jetbrains.research.benchmark.assistant.vcs.repository.metadata

import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import io.mockk.mockk
import io.mockk.coEvery
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

class GradleProjectMetaDataProviderTest {

    @Test
    fun `test hasDependency identifies declared and missing dependencies`() = runTest {
        val buildGradleContent = """
        plugins {
            id 'java'
        }

        group = 'com.example'
        version = '1.0-SNAPSHOT'

        repositories {
            mavenCentral()
        }

        dependencies {
            implementation 'org.apache.commons:commons-lang3:3.12.0'
            testImplementation 'junit:junit:4.13.2'
        }
    """.trimIndent()

        val projectPaths: Set<String> = setOf(
            "build.gradle",
            "settings.gradle",
            "src/main/java/com/example/App.java",
            "src/test/java/com/example/AppTest.java",
            "README.md",
            "gradle/wrapper/gradle-wrapper.properties"
        )

        val repoService = mockk<RepoService>()
        // Delegate to the interface's default readFiles implementation, which fans out to
        // the stubbed getFileContentAtCommit calls below.
        coEvery { repoService.readFiles(any(), any(), any(), any()) } coAnswers { callOriginal() }
        val otherGradleFiles = listOf("gradle/libs.versions.toml", "build.gradle.kts", "settings.gradle", "settings.gradle.kts", "gradle.properties")
        coEvery { repoService.getFileContentAtCommit(any(), any(), any(), eq("build.gradle")) } returns buildGradleContent
        coEvery { repoService.getFileContentAtCommit(any(), any(), any(), match { it in otherGradleFiles }) } returns null

        val provider = GradleProjectMetadataProvider(repoService)
        provider.matches("","","", projectPaths)

		assert(!provider.hasDependency("com.example:nonexistent-library"))    // Not present
        assert(!provider.hasDependency("junit:junit:5.0.0"))                  // Wrong version
        assert(provider.hasDependency("junit:junit"))                         // Declared in build.gradle
        assert(provider.hasDependency("org.apache.commons:commons-lang3"))    // Declared in build.gradle
    }

    @Test
    fun `test hasDependency identifies dependencies in other modules`() = runTest{
        val repoService = createRepoServiceMockForOtherModulesTest()
        val projectPaths: Set<String> = setOf(
            "some-module/build.gradle",
            "build.gradle",
            "settings.gradle",
            "src/main/java/com/example/App.java",
            "src/test/java/com/example/AppTest.java",
            "README.md",
            "gradle/wrapper/gradle-wrapper.properties"
        )

        val provider = GradleProjectMetadataProvider(repoService, 2)
        provider.matches("","","", projectPaths)

        assert(!provider.hasDependency("com.example:nonexistent-library"))
        assert(!provider.hasDependency("junit:junit:5.0.0"))
        assert(provider.hasDependency("junit:junit:4.13.2"))
        assert(provider.hasDependency("junit:junit"))
        assert(provider.hasDependency("org.apache.commons:commons-lang3"))
        assert(provider.hasDependency("root-library"))
    }


    @Test
    fun `test hasDependency limits traversal of other modules to depth`() = runTest{
        val repoService = createRepoServiceMockForOtherModulesTest()
        val projectPaths: Set<String> = setOf(
            "some-module/build.gradle",
            "build.gradle",
            "settings.gradle",
            "src/main/java/com/example/App.java",
            "src/test/java/com/example/AppTest.java",
            "README.md",
            "gradle/wrapper/gradle-wrapper.properties"
        )

        val provider = GradleProjectMetadataProvider(repoService, 1)
        provider.matches("","","", projectPaths)

        assert(!provider.hasDependency("com.example:nonexistent-library"))
        assert(!provider.hasDependency("junit:junit:5.0.0"))
        assert(!provider.hasDependency("junit:junit:4.13.2"))
        assert(!provider.hasDependency("junit:junit"))
        assert(!provider.hasDependency("org.apache.commons:commons-lang3"))
        assert(provider.hasDependency("root-library"))
    }

    private fun createRepoServiceMockForOtherModulesTest(): RepoService {
        val rootBuildGradleContent = """
            plugins {
                id 'java'
            }

            group = 'com.example'
            version = '1.0-SNAPSHOT'

            repositories {
                mavenCentral()
            }

            dependencies {
                implementation 'com.example:root-library"
            }
        """.trimIndent()

        val subModuleBuildGradleContent = """
            plugins {
                id 'java'
            }

            group = 'com.example'
            version = '1.0-SNAPSHOT'

            repositories {
                mavenCentral()
            }

            dependencies {
                implementation 'org.apache.commons:commons-lang3:3.12.0'
                testImplementation 'junit:junit:4.13.2'
            }
        """.trimIndent()

        val otherGradleFiles = listOf("gradle/libs.versions.toml", "build.gradle.kts", "settings.gradle", "settings.gradle.kts", "gradle.properties")
        val repoService = mockk<RepoService>()
        // Delegate to the interface's default readFiles implementation, which fans out to
        // the stubbed getFileContentAtCommit calls below.
        coEvery { repoService.readFiles(any(), any(), any(), any()) } coAnswers { callOriginal() }
        coEvery { repoService.getFileContentAtCommit(any(), any(), any(), eq("some-module/build.gradle")) } returns subModuleBuildGradleContent
        coEvery { repoService.getFileContentAtCommit(any(), any(), any(), eq("build.gradle")) } returns rootBuildGradleContent
        coEvery { repoService.getFileContentAtCommit(any(), any(), any(), match { it in otherGradleFiles }) } returns null
        return repoService
    }

    @Test
    fun `hasDependency resolves dependencies from version catalog in TOML`() = runTest {
        val repoService = mockk<RepoService>()
        // Delegate to the interface's default readFiles implementation, which fans out to
        // the stubbed getFileContentAtCommit calls below.
        coEvery { repoService.readFiles(any(), any(), any(), any()) } coAnswers { callOriginal() }
        val tomlContent = """
        [libraries]
        junit = { module = "junit:junit", version = "4.13.2" }
        kotlin-stdlib = { module = "org.jetbrains.kotlin:kotlin-stdlib", version = "1.8.0" }
    """.trimIndent()
        val buildGradleContent = """
        dependencies {
            implementation(libs.kotlin.stdlib)
            testImplementation(libs.junit)
        }
    """.trimIndent()

        val projectPaths = setOf(
            "build.gradle.kts",
            "gradle/libs.versions.toml",
            "src/main/kotlin/com/example/App.kt"
        )

        val otherGradleFiles = listOf("build.gradle", "settings.gradle", "settings.gradle.kts", "gradle.properties")

        coEvery { repoService.getFileContentAtCommit(any(), any(), any(), eq("build.gradle.kts")) } returns buildGradleContent
        coEvery { repoService.getFileContentAtCommit(any(), any(), any(), eq("gradle/libs.versions.toml")) } returns tomlContent
        coEvery { repoService.getFileContentAtCommit(any(), any(), any(), match { it in otherGradleFiles }) } returns null

        val provider = GradleProjectMetadataProvider(repoService)
        provider.matches("","","", projectPaths)

        assert(provider.hasDependency("junit:junit"))
        assert(provider.hasDependency("org.jetbrains.kotlin:kotlin-stdlib"))
        assert(!provider.hasDependency("com.example:nonexistent-library"))
    }
}
