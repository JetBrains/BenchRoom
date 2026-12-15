package org.jetbrains.research.benchmark.assistant.vcs.repository.metadata

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MavenProjectMetadataProviderTest {

    @Test
    fun `test hasDependency identifies declared and missing dependencies`() = runTest {
        val pomXmlContent = """
            <project>
                <modelVersion>4.0.0</modelVersion>
                <groupId>com.example</groupId>
                <artifactId>demo-app</artifactId>
                <version>1.0-SNAPSHOT</version>
                <dependencies>
                    <dependency>
                        <groupId>org.apache.commons</groupId>
                        <artifactId>commons-lang3</artifactId>
                        <version>3.12.0</version>
                    </dependency>
                    <dependency>
                        <groupId>junit</groupId>
                        <artifactId>junit</artifactId>
                        <version>4.13.2</version>
                        <scope>test</scope>
                    </dependency>
                </dependencies>
            </project>
        """.trimIndent()

        val projectPaths: Set<String> = setOf(
            "pom.xml",
            "src/main/java/com/example/App.java",
            "src/test/java/com/example/AppTest.java",
            "README.md"
        )

        val repoService = mockk<RepoService>()
        // Delegate to the interface's default readFiles implementation, which fans out to
        // the stubbed getFileContentAtCommit calls below.
        coEvery { repoService.readFiles(any(), any(), any(), any()) } coAnswers { callOriginal() }

        coEvery { repoService.getFileContentAtCommit(any(), any(), any(), match { it == "pom.xml" }) } returns pomXmlContent

        val provider = MavenProjectMetadataProvider(repoService)
        provider.matches("","","", projectPaths)

        assert(!provider.hasDependency("com.example:nonexistent-library"))      // Not present
        assert(!provider.hasDependency("junit:junit:5.0.0"))                   // Wrong version
        assert(provider.hasDependency("junit:junit"))                          // Declared in pom.xml
        assert(provider.hasDependency("org.apache.commons:commons-lang3"))     // Declared in pom.xml
    }

    @Test
    fun `test hasDependency identifies dependencies in other modules`() = runTest {
        val repoService = createRepoServiceMockForOtherModulesTest()

        val projectPaths: Set<String> = setOf(
            "some-module/pom.xml",
            "pom.xml",
            "src/main/java/com/example/App.java",
            "src/test/java/com/example/AppTest.java",
            "README.md"
        )

        val provider = MavenProjectMetadataProvider(repoService, 2)
        provider.matches("","","", projectPaths)

        assertFalse(provider.hasDependency("com.example:nonexistent-library"))
        assertFalse(provider.hasDependency("junit:junit:5.0.0"))
        assertTrue(provider.hasDependency("junit:junit:4.13.2"))
        assertTrue(provider.hasDependency("junit:junit"))
        assertTrue(provider.hasDependency("org.apache.commons:commons-lang3"))
        assertTrue(provider.hasDependency("com.example:root-library"))
    }

    @Test
    fun `test hasDependency limits traversal of other modules to depth`() = runTest {
        val repoService = createRepoServiceMockForOtherModulesTest()

        val projectPaths: Set<String> = setOf(
            "some-module/pom.xml",
            "pom.xml",
            "src/main/java/com/example/App.java",
            "src/test/java/com/example/AppTest.java",
            "README.md"
        )

        val provider = MavenProjectMetadataProvider(repoService, 1)
        provider.matches("","","", projectPaths)

        assertFalse(provider.hasDependency("com.example:nonexistent-library"))
        assertFalse(provider.hasDependency("junit:junit:5.0.0"))
        assertFalse(provider.hasDependency("junit:junit:4.13.2"))
        assertFalse(provider.hasDependency("junit:junit"))
        assertFalse(provider.hasDependency("org.apache.commons:commons-lang3"))
        assertTrue(provider.hasDependency("com.example:root-library"))
    }

    private fun createRepoServiceMockForOtherModulesTest(): RepoService {
        val rootPomContent = """
            <project>
                <modelVersion>4.0.0</modelVersion>
                <groupId>com.example</groupId>
                <artifactId>root-project</artifactId>
                <version>1.0-SNAPSHOT</version>
                <modules>
                    <module>some-module</module>
                </modules>
                <dependencies>
                    <dependency>
                        <groupId>com.example</groupId>
                        <artifactId>root-library</artifactId>
                        <version>0.1.0</version>
                    </dependency>
                </dependencies>
            </project>
        """.trimIndent()

        val submodulePomContent = """
            <project>
                <modelVersion>4.0.0</modelVersion>
                <groupId>com.example</groupId>
                <artifactId>some-module</artifactId>
                <version>1.0-SNAPSHOT</version>
                <dependencies>
                    <dependency>
                        <groupId>org.apache.commons</groupId>
                        <artifactId>commons-lang3</artifactId>
                        <version>3.12.0</version>
                    </dependency>
                    <dependency>
                        <groupId>junit</groupId>
                        <artifactId>junit</artifactId>
                        <version>4.13.2</version>
                        <scope>test</scope>
                    </dependency>
                </dependencies>
            </project>
        """.trimIndent()

        val repoService = mockk<RepoService>()
        // Delegate to the interface's default readFiles implementation, which fans out to
        // the stubbed getFileContentAtCommit calls below.
        coEvery { repoService.readFiles(any(), any(), any(), any()) } coAnswers { callOriginal() }
        val allowedPoms = listOf("pom.xml", "some-module/pom.xml")
        coEvery { repoService.getFileContentAtCommit(any(), any(), any(), match { it in allowedPoms }) } answers {
            when (args[3]) {
                "pom.xml" -> rootPomContent
                "some-module/pom.xml" -> submodulePomContent
                else -> null
            }
        }

        return repoService
    }

    @Test
    fun `hasDependency recognizes dependencies with scope and classifier`() = runTest {
        val pomXmlContent = """
            <project>
                <modelVersion>4.0.0</modelVersion>
                <groupId>com.example</groupId>
                <artifactId>demo-app</artifactId>
                <version>1.0-SNAPSHOT</version>
                <dependencies>
                    <dependency>
                        <groupId>org.mockito</groupId>
                        <artifactId>mockito-core</artifactId>
                        <version>4.11.0</version>
                        <scope>test</scope>
                    </dependency>
                    <dependency>
                        <groupId>org.slf4j</groupId>
                        <artifactId>slf4j-api</artifactId>
                        <version>2.0.7</version>
                        <classifier>sources</classifier>
                    </dependency>
                </dependencies>
            </project>
        """.trimIndent()

        val projectPaths: Set<String> = setOf("pom.xml")

        val repoService = mockk<RepoService>()
        // Delegate to the interface's default readFiles implementation, which fans out to
        // the stubbed getFileContentAtCommit calls below.
        coEvery { repoService.readFiles(any(), any(), any(), any()) } coAnswers { callOriginal() }
        coEvery { repoService.getFileContentAtCommit(any(), any(), any(), match { it == "pom.xml" }) } returns pomXmlContent

        val provider = MavenProjectMetadataProvider(repoService)
        provider.matches("","","", projectPaths)

        assert(provider.hasDependency("org.mockito:mockito-core"))
        assert(provider.hasDependency("org.slf4j:slf4j-api"))
        assert(!provider.hasDependency("org.mockito:mockito-inline"))
    }

    @Test
    fun `hasParentDependency does not match when there is no parent tag` () = runTest {
        val pomXmlContent = """
            <project>
                <groupId>org.springframework.samples</groupId>
                <artifactId>spring-petclinic</artifactId>
                <version>3.5.0-SNAPSHOT</version>
            
                <name>petclinic</name>
            </project>
        """.trimIndent()
        val projectPaths: Set<String> = setOf("pom.xml")

        val repoService = mockk<RepoService>()
        // Delegate to the interface's default readFiles implementation, which fans out to
        // the stubbed getFileContentAtCommit calls below.
        coEvery { repoService.readFiles(any(), any(), any(), any()) } coAnswers { callOriginal() }
        coEvery { repoService.getFileContentAtCommit(any(), any(), any(), match { it == "pom.xml" }) } returns pomXmlContent

        val provider = MavenProjectMetadataProvider(repoService)
        provider.matches("","","", projectPaths)

        assertFalse(provider.hasParentDependency("org.springframework.boot:spring-boot-starter-parent"))
    }

    @Test
    fun `hasParentDependency does not identify dependency in submodule` () = runTest {
        val pomXmlContent = """
            <project>
                <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-parent</artifactId>
                    <version>3.5.0</version>
                </parent>
            
                <groupId>org.springframework.samples</groupId>
                <artifactId>spring-petclinic</artifactId>
                <version>3.5.0-SNAPSHOT</version>
            
                <name>petclinic</name>
            </project>
        """.trimIndent()
        val projectPaths: Set<String> = setOf("submodule/pom.xml")

        val repoService = mockk<RepoService>()
        // Delegate to the interface's default readFiles implementation, which fans out to
        // the stubbed getFileContentAtCommit calls below.
        coEvery { repoService.readFiles(any(), any(), any(), any()) } coAnswers { callOriginal() }
        coEvery { repoService.getFileContentAtCommit(any(), any(), any(), match { it == "submodule/pom.xml" }) } returns pomXmlContent

        val provider = MavenProjectMetadataProvider(repoService)
        provider.matches("","","", projectPaths)

        assertFalse(provider.hasParentDependency("org.springframework.boot:spring-boot-starter-parent"))
    }

    @Test
    fun `hasParentDependency identifies correct dependency` () = runTest {
        val pomXmlContent = """
            <project>
                <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-parent</artifactId>
                    <version>3.5.0</version>
                </parent>
            
                <groupId>org.springframework.samples</groupId>
                <artifactId>spring-petclinic</artifactId>
                <version>3.5.0-SNAPSHOT</version>
            
                <name>petclinic</name>
            </project>
        """.trimIndent()
        val projectPaths: Set<String> = setOf("pom.xml")

        val repoService = mockk<RepoService>()
        // Delegate to the interface's default readFiles implementation, which fans out to
        // the stubbed getFileContentAtCommit calls below.
        coEvery { repoService.readFiles(any(), any(), any(), any()) } coAnswers { callOriginal() }
        coEvery { repoService.getFileContentAtCommit(any(), any(), any(), match { it == "pom.xml" }) } returns pomXmlContent

        val provider = MavenProjectMetadataProvider(repoService)
        provider.matches("","","", projectPaths)

        assertFalse(provider.hasParentDependency("org.stink.boot:spring-boot-starter-parent"))
        assertFalse(provider.hasParentDependency("org.springframework.boot:stink-boot-starter-parent"))
        assertTrue(provider.hasParentDependency("org.springframework.boot:spring-boot-starter-parent"))
    }

}