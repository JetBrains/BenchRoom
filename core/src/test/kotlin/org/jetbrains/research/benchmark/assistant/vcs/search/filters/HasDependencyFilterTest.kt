package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import io.mockk.coEvery
import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class HasDependencyFilterTest : RepositoryFilterTest() {

    val pomXmlPath = "pom.xml"
    val pomXmlContent = """
            <dependencies>
                <!-- Kotlin Standard Library -->
                <dependency>
                    <groupId>org.jetbrains.kotlin</groupId>
                    <artifactId>kotlin-stdlib</artifactId>
                    <version>1.8.0</version>
                </dependency>

                <!-- JUnit 4 for Testing -->
                <dependency>
                    <groupId>junit</groupId>
                    <artifactId>junit</artifactId>
                    <version>4.13.2</version>
                    <scope>test</scope>
                </dependency>
            </dependencies>
        """.trimIndent()

    val mockRepoService = createMockRepoService(
        filePaths = setOf(pomXmlPath),
        getFileContent = { pomXmlContent },
    )

    @Test
    fun `test filter accepts repository with all required dependencies`() = runTest {
        // Setup
        val filter = HasDependencyFilter(
            hasAllDependencies = listOf("org.jetbrains.kotlin:kotlin-stdlib", "junit:junit"),
            hasAtLeastOneDependencies = emptyList(),
            repoService = mockRepoService,
        )

        // Execute & Verify
        assertTrue(filter.validate(createMockRepository()), "Repository with all required dependencies should be accepted")
    }

    @Test
    fun `test filter rejects repository missing some dependencies`() = runTest {
        // Setup
        val filter = HasDependencyFilter(
            hasAllDependencies = listOf("org.jetbrains.kotlin:kotlin-stdlib", "missing:dependency"),
            hasAtLeastOneDependencies = emptyList(),
            repoService = mockRepoService,
        )

        // Execute & Verify
        assertFalse(filter.validate(createMockRepository()), "Repository missing some dependencies should be rejected")
    }

    @Test
    fun `test filter accepts repository containing at least one of the dependencies`() = runTest {
        // Setup: only one of the two patterns is present in the pom
        val filter = HasDependencyFilter(
            hasAllDependencies = emptyList(),
            hasAtLeastOneDependencies = listOf("junit:junit", "com.example:absent"),
            repoService = mockRepoService,
        )

        // Execute & Verify
        assertTrue(filter.validate(createMockRepository()), "Repository declaring at least one of the dependencies should be accepted")
    }

    @Test
    fun `test filter rejects repository containing none of the at-least-one dependencies`() = runTest {
        // Setup
        val filter = HasDependencyFilter(
            hasAllDependencies = emptyList(),
            hasAtLeastOneDependencies = listOf("com.example:absent", "other:missing"),
            repoService = mockRepoService,
        )

        // Execute & Verify
        assertFalse(filter.validate(createMockRepository()), "Repository declaring none of the at-least-one dependencies should be rejected")
    }

    @Test
    fun `test filter combines all and at-least-one constraints`() = runTest {
        // Setup: kotlin-stdlib is required, and one of junit / an absent lib must also be present
        val filter = HasDependencyFilter(
            hasAllDependencies = listOf("org.jetbrains.kotlin:kotlin-stdlib"),
            hasAtLeastOneDependencies = listOf("junit:junit", "com.example:absent"),
            repoService = mockRepoService,
        )

        // Execute & Verify
        assertTrue(filter.validate(createMockRepository()), "Both constraints are satisfied, so the repository should be accepted")
    }

    @Test
    fun `test filter rejects when the all constraint holds but the at-least-one constraint does not`() = runTest {
        // Setup
        val filter = HasDependencyFilter(
            hasAllDependencies = listOf("org.jetbrains.kotlin:kotlin-stdlib"),
            hasAtLeastOneDependencies = listOf("com.example:absent", "other:missing"),
            repoService = mockRepoService,
        )

        // Execute & Verify
        assertFalse(filter.validate(createMockRepository()), "The at-least-one constraint is unmet, so the repository should be rejected")
    }

    @Test
    fun `test filter rejects repository when no build files are found`() = runTest {
        // Setup
        coEvery { mockRepoService.getPathsRecursively(any(), any(), any()) } returns emptySet()
        val filter = HasDependencyFilter(
            hasAllDependencies = listOf("org.jetbrains.kotlin:kotlin-stdlib"),
            hasAtLeastOneDependencies = emptyList(),
            repoService = mockRepoService,
        )

        // Execute & Verify
        assertFalse(filter.validate(createMockRepository()), "Repository with no build files found should be rejected (filter skipped)")
    }

    @Test
    fun `test filter accepts repository when both dependency lists are empty`() = runTest {
        // Setup
        val filter = HasDependencyFilter(
            hasAllDependencies = emptyList(),
            hasAtLeastOneDependencies = emptyList(),
            repoService = mockRepoService,
        )

        // Execute & Verify
        assertTrue(filter.validate(createMockRepository()), "Repository should be accepted when both dependency lists are empty")
    }

    @Test
    fun `test filter detects Gradle dependencies declared in build gradle`() = runTest {
        // Setup
        val buildGradle = "dependencies {\n" +
            "    implementation 'org.jetbrains.kotlin:kotlin-stdlib:1.8.0'\n" +
            "    testImplementation 'junit:junit:4.13.2'\n" +
            "}\n"
        val repoService = createMockRepoService(filePaths = setOf("build.gradle"), getFileContent = { buildGradle })
        val filter = HasDependencyFilter(
            hasAllDependencies = listOf("org.jetbrains.kotlin:kotlin-stdlib", "junit:junit"),
            hasAtLeastOneDependencies = emptyList(),
            repoService = repoService,
        )

        // Execute & Verify
        assertTrue(filter.validate(createMockRepository()), "Gradle build file dependencies should be matched")
    }

    @Test
    fun `test filter detects a NuGet dependency in a C# project file`() = runTest {
        // Setup
        val csproj = """
            <Project Sdk="Microsoft.NET.Sdk.Web">
                <ItemGroup>
                    <PackageReference Include="Microsoft.EntityFrameworkCore" Version="8.0.0" />
                    <PackageReference Include="Npgsql" Version="8.0.0" />
                </ItemGroup>
            </Project>
        """.trimIndent()
        val repoService = createMockRepoService(filePaths = setOf("WebApp.csproj"), getFileContent = { csproj })
        val filter = HasDependencyFilter(
            hasAllDependencies = listOf("Microsoft.EntityFrameworkCore", "Npgsql"),
            hasAtLeastOneDependencies = emptyList(),
            repoService = repoService,
        )

        // Execute & Verify
        assertTrue(filter.validate(createMockRepository()), "C# .csproj PackageReferences should be matched")
    }

    @Test
    fun `test filter detects npm dependencies in package json`() = runTest {
        // Setup
        val packageJson = """
            {
              "dependencies": {
                "express": "^4.18.0",
                "pg": "^8.11.0"
              }
            }
        """.trimIndent()
        val repoService = createMockRepoService(filePaths = setOf("package.json"), getFileContent = { packageJson })
        val filter = HasDependencyFilter(
            hasAllDependencies = listOf("express", "pg"),
            hasAtLeastOneDependencies = emptyList(),
            repoService = repoService,
        )

        // Execute & Verify
        assertTrue(filter.validate(createMockRepository()), "Node package.json dependencies should be matched")
    }

    @Test
    fun `test filter rejects a Node repository missing a required dependency`() = runTest {
        // Setup
        val packageJson = """
            {
              "dependencies": {
                "express": "^4.18.0"
              }
            }
        """.trimIndent()
        val repoService = createMockRepoService(filePaths = setOf("package.json"), getFileContent = { packageJson })
        val filter = HasDependencyFilter(
            hasAllDependencies = listOf("express", "mongoose"),
            hasAtLeastOneDependencies = emptyList(),
            repoService = repoService,
        )

        // Execute & Verify
        assertFalse(filter.validate(createMockRepository()), "A missing npm dependency should reject the repository")
    }

    @Test
    fun `test filter detects Go module dependencies in go mod`() = runTest {
        // Setup
        val goMod = """
            module github.com/example/app

            go 1.21

            require (
                github.com/gin-gonic/gin v1.9.1
                gorm.io/gorm v1.25.0
            )
        """.trimIndent()
        val repoService = createMockRepoService(filePaths = setOf("go.mod"), getFileContent = { goMod })
        val filter = HasDependencyFilter(
            hasAllDependencies = listOf("gin-gonic/gin", "gorm.io/gorm"),
            hasAtLeastOneDependencies = emptyList(),
            repoService = repoService,
        )

        // Execute & Verify
        assertTrue(filter.validate(createMockRepository()), "Go module requires should be matched")
    }

    @Test
    fun `test filter detects Ruby gems in a Gemfile`() = runTest {
        // Setup
        val gemfile = """
            source 'https://rubygems.org'
            gem 'rails', '~> 7.1'
            gem 'pg'
        """.trimIndent()
        val repoService = createMockRepoService(filePaths = setOf("Gemfile"), getFileContent = { gemfile })
        val filter = HasDependencyFilter(
            hasAllDependencies = listOf("rails", "pg"),
            hasAtLeastOneDependencies = emptyList(),
            repoService = repoService,
        )

        // Execute & Verify
        assertTrue(filter.validate(createMockRepository()), "Ruby Gemfile gems should be matched")
    }

    @Test
    fun `test filter detects PHP packages in composer json`() = runTest {
        // Setup
        val composerJson = """
            {
              "require": {
                "laravel/framework": "^10.0",
                "doctrine/orm": "^2.15"
              }
            }
        """.trimIndent()
        val repoService = createMockRepoService(filePaths = setOf("composer.json"), getFileContent = { composerJson })
        val filter = HasDependencyFilter(
            hasAllDependencies = listOf("laravel/framework", "doctrine/orm"),
            hasAtLeastOneDependencies = emptyList(),
            repoService = repoService,
        )

        // Execute & Verify
        assertTrue(filter.validate(createMockRepository()), "PHP composer.json packages should be matched")
    }

    @Test
    fun `test filter detects Python dependencies declared in pyproject toml`() = runTest {
        // Setup
        val pyproject = """
            [project]
            name = "svc"
            dependencies = ["Django>=5.0", "psycopg[binary]>=3.1"]
        """.trimIndent()
        val repoService = createMockRepoService(filePaths = setOf("pyproject.toml"), getFileContent = { pyproject })
        val filter = HasDependencyFilter(
            hasAllDependencies = listOf("(?i)django", "psycopg"),
            hasAtLeastOneDependencies = emptyList(),
            repoService = repoService,
        )

        // Execute & Verify
        assertTrue(filter.validate(createMockRepository()), "Python pyproject.toml dependencies should be matched")
    }

    @Test
    fun `test filter matches a dependency pattern as a regex`() = runTest {
        // Setup
        val requirements = "psycopg2-binary==2.9\nfastapi==0.110\n"
        val repoService = createMockRepoService(filePaths = setOf("requirements.txt"), getFileContent = { requirements })
        val filter = HasDependencyFilter(
            hasAllDependencies = listOf("psycopg2?", "fast(api|http)"),
            hasAtLeastOneDependencies = emptyList(),
            repoService = repoService,
        )

        // Execute & Verify
        assertTrue(filter.validate(createMockRepository()), "Dependency entries should be honored as regex patterns")
    }
}
