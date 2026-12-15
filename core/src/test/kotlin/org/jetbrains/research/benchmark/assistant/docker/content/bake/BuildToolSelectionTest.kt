package org.jetbrains.research.benchmark.assistant.docker.content.bake

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Which build tools' handlers a project gets, from its root entries and test commands, where nothing recognised means
 * Gradle and Maven, and the dependency lines a test patch adds to build files.
 */
class BuildToolSelectionTest {

    @Test
    fun `build tools of mvn test -Dtest=SumTest`() {
        assertEquals(setOf(MavenBakeSupport), selectBuildTools(rootEntries = emptyList(), testCommands = listOf("mvn test -Dtest=SumTest")))
    }

    @Test
    fun `build tools of dot-slash mvnw -pl core test`() {
        assertEquals(setOf(MavenBakeSupport), selectBuildTools(rootEntries = emptyList(), testCommands = listOf("./mvnw -pl core test")))
    }

    @Test
    fun `build tools of dot-slash gradlew colon core colon test --tests X`() {
        assertEquals(setOf(GradleBakeSupport), selectBuildTools(rootEntries = emptyList(), testCommands = listOf("./gradlew :core:test --tests X")))
    }

    @Test
    fun `build tools of gradle test`() {
        assertEquals(setOf(GradleBakeSupport), selectBuildTools(rootEntries = emptyList(), testCommands = listOf("gradle test")))
    }

    @Test
    fun `build tools of cd sub && mvn test`() {
        assertEquals(setOf(MavenBakeSupport), selectBuildTools(rootEntries = emptyList(), testCommands = listOf("cd sub && mvn test")))
    }

    @Test
    fun `build tools of (gradlew test)`() {
        assertEquals(setOf(GradleBakeSupport), selectBuildTools(rootEntries = emptyList(), testCommands = listOf("(gradlew test)")))
    }

    @Test
    fun `build tools of make test`() {
        assertEquals(setOf(GradleBakeSupport, MavenBakeSupport), selectBuildTools(rootEntries = emptyList(), testCommands = listOf("make test")))
    }

    @Test
    fun `build tools of mvnwrapper-ish test`() {
        assertEquals(setOf(GradleBakeSupport, MavenBakeSupport), selectBuildTools(rootEntries = emptyList(), testCommands = listOf("mvnwrapper-ish test")))
    }

    @Test
    fun `build tools of dot-slash gradle-tool --gradle-user-home x`() {
        assertEquals(setOf(GradleBakeSupport), selectBuildTools(rootEntries = emptyList(), testCommands = listOf("./gradle-tool --gradle-user-home x")))
    }

    @Test
    fun `build tools of mvn test, dot-slash gradlew test`() {
        assertEquals(setOf(GradleBakeSupport, MavenBakeSupport), selectBuildTools(rootEntries = emptyList(), testCommands = listOf("mvn test", "./gradlew test")))
    }

    @Test
    fun `build tools of no test commands`() {
        assertEquals(setOf(GradleBakeSupport, MavenBakeSupport), selectBuildTools(rootEntries = emptyList(), testCommands = listOf()))
    }

    @Test
    fun `root markers count next to the test commands`() {
        assertEquals(setOf(GradleBakeSupport, MavenBakeSupport), selectBuildTools(rootEntries = listOf("build.gradle.kts"), testCommands = listOf("mvn test")))
        assertEquals(setOf(MavenBakeSupport), selectBuildTools(rootEntries = listOf("pom.xml", ".mvn", "src"), testCommands = listOf("make test")))
        assertEquals(setOf(GradleBakeSupport), selectBuildTools(rootEntries = listOf("gradlew", "README.md"), testCommands = emptyList()))
    }


    @Test
    fun `quoted wrapper commands are still Gradle and Maven commands`() {
        assertEquals(setOf(GradleBakeSupport), selectBuildTools(rootEntries = emptyList(), testCommands = listOf("bash -c \"./gradlew test\"")))
        assertEquals(setOf(MavenBakeSupport), selectBuildTools(rootEntries = emptyList(), testCommands = listOf("bash -c './mvnw test'")))
    }


    @Test
    fun `Bazel root markers alone do not select Bazel`() {
        assertEquals(setOf(GradleBakeSupport), selectBuildTools(rootEntries = listOf("MODULE.bazel", "WORKSPACE", "build.gradle"), testCommands = listOf("make test")))
    }

    @Test
    fun `dependencies added by a test patch, gradle dependency`() {
        assertEquals(listOf("+    testImplementation(\"io.mockk:mockk:1.13.8\")"), dependenciesAddedBy("diff --git a/build.gradle.kts b/build.gradle.kts\n--- a/build.gradle.kts\n+++ b/build.gradle.kts\n@@ -1 +1,2 @@\n+    testImplementation(\"io.mockk:mockk:1.13.8\")\n"))
    }

    @Test
    fun `dependencies added by a test patch, version catalog`() {
        assertEquals(listOf("+mockk = \"1.13.8\"", "+mockk-lib = { module = \"io.mockk:mockk\" }"), dependenciesAddedBy("diff --git a/gradle/libs.versions.toml b/gradle/libs.versions.toml\n+mockk = \"1.13.8\"\n+mockk-lib = { module = \"io.mockk:mockk\" }\n"))
    }

    @Test
    fun `dependencies added by a test patch, maven dependency`() {
        assertEquals(listOf("+    <dependency>", "+      <artifactId>mockk</artifactId>", "+      <version>1.13.8</version>"), dependenciesAddedBy("diff --git a/pom.xml b/pom.xml\n+    <dependency>\n+      <artifactId>mockk</artifactId>\n+      <version>1.13.8</version>\n"))
    }

    @Test
    fun `dependencies added by a test patch, test file only`() {
        assertEquals(listOf(), dependenciesAddedBy("diff --git a/src/test/kotlin/SumTest.kt b/src/test/kotlin/SumTest.kt\n+    implementation(\"not a build file\")\n"))
    }

    @Test
    fun `dependencies added by a test patch, build file then test file`() {
        assertEquals(listOf("+    api 'x:y:1'"), dependenciesAddedBy("diff --git a/build.gradle b/build.gradle\n+    api 'x:y:1'\ndiff --git a/src/Foo.kt b/src/Foo.kt\n+    implementation('ignored')\n"))
    }

    @Test
    fun `dependencies added by a test patch, removed dependency`() {
        assertEquals(listOf(), dependenciesAddedBy("diff --git a/build.gradle b/build.gradle\n-    implementation 'x:y:1'\n"))
    }

    @Test
    fun `dependencies added by a test patch, a Gradle line in a pom is not a Maven dependency`() {
        assertEquals(listOf(), dependenciesAddedBy("diff --git a/pom.xml b/pom.xml\n+    implementation 'x:y:1'\n"))
    }
}
