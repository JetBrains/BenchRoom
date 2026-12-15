package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HasParentDependencyFilterTest : RepositoryFilterTest() {

    val pomXmlPath = "pom.xml"
    val pomXmlContentWithoutParent = """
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
    val pomXmlContentWithParent = """
            <project>
                <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-parent</artifactId>
                    <version>3.2.5</version>
                    <relativePath/> <!-- lookup parent from repository -->
                </parent>

                $pomXmlContentWithoutParent
            </project>
        """.trimIndent()

    val buildGradlePath = "build.gradle"
    val buildGradleContent = """
        dependencies {
            implementation 'org.jetbrains.kotlin:kotlin-stdlib:1.8.0'
            testImplementation 'junit:junit:4.13.2'
        }
    """.trimIndent()

    @Test
    fun `filter rejects repository without required dependency`() = runTest {
        val dependency = "org.springframework.boot:spring-boot-starter-parent"

        val mockRepoService = createMockRepoService(
            filePaths = setOf(pomXmlPath), getFileContent = { pomXmlContentWithoutParent }
        )
        val filter = HasParentDependencyFilter(listOf(dependency), mockRepoService)
        val repo = createMockRepository()

        val result = filter.validate(repo)

        assertFalse(result, "Repository without required parent dependency should be rejected.")
    }

    @Test
    fun `filter accepts repository with required dependency`() = runTest {
        val dependency = "org.springframework.boot:spring-boot-starter-parent"

        val mockRepoService = createMockRepoService(
            filePaths = setOf(pomXmlPath), getFileContent = { pomXmlContentWithParent }
        )

        val filter = HasParentDependencyFilter(listOf(dependency), mockRepoService)
        val repo = createMockRepository()

        val result = filter.validate(repo)

        assertTrue(result, "Repository with required parent dependency should be accepted.")
    }


    @Test
    fun `test filter rejects repository when no build files are found`() = runTest {
        val dependency = "org.springframework.boot:spring-boot-starter-parent"

        val mockRepoService = createMockRepoService(filePaths = emptySet())

        val filter = HasParentDependencyFilter(listOf(dependency), mockRepoService)
        val repo = createMockRepository()

        val result = filter.validate(repo)

        assertFalse(result, "Repository with no build files found should be rejected (filter skipped)")
    }

    @Test
    fun `filter accepts every repository when no dependency is configured`() = runTest {
        val mockRepoService = createMockRepoService(
            filePaths = setOf(pomXmlPath), getFileContent = { pomXmlContentWithoutParent }
        )
        val repo = createMockRepository()

        // Blanks are dropped rather than matched: an empty pattern matches any coordinate.
        for (parents in listOf(emptyList(), listOf(""), listOf("   "), listOf("", "  "))) {
            val result = HasParentDependencyFilter(parents, mockRepoService).validate(repo)

            assertTrue(result, "A $parents parent dependency list should accept every repository.")
        }
    }

    @Test
    fun `filter accepts repository matching any one of several parents`() = runTest {
        val mockRepoService = createMockRepoService(
            filePaths = setOf(pomXmlPath), getFileContent = { pomXmlContentWithParent }
        )
        val repo = createMockRepository()
        val parents = listOf("com.fasterxml.jackson:jackson-bom", "org.springframework.boot:spring-boot-starter-parent")

        val result = HasParentDependencyFilter(parents, mockRepoService).validate(repo)

        assertTrue(result, "A repository whose parent matches any listed pattern should be accepted.")
    }

    @Test
    fun `filter rejects repository matching none of several parents`() = runTest {
        val mockRepoService = createMockRepoService(
            filePaths = setOf(pomXmlPath), getFileContent = { pomXmlContentWithParent }
        )
        val repo = createMockRepository()
        val parents = listOf("com.fasterxml.jackson:jackson-bom", "org.apache:apache")

        val result = HasParentDependencyFilter(parents, mockRepoService).validate(repo)

        assertFalse(result, "A repository whose parent matches no listed pattern should be rejected.")
    }

    @Test
    fun `filter rejects repository with incompatible build system`() = runTest {
        val dependency = "org.springframework.boot:spring-boot-starter-parent"

        val mockRepoService = createMockRepoService(
            filePaths = setOf(buildGradlePath), getFileContent = { buildGradleContent }
        )

        val filter = HasParentDependencyFilter(listOf(dependency), mockRepoService)
        val repo = createMockRepository()

        val result = filter.validate(repo)

        assertFalse(result, "Repository with incompatible build system & parent dependency should be rejected.")
    }
}