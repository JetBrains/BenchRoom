package org.jetbrains.research.benchmark.assistant.docker.content.bake

import kotlin.time.Duration.Companion.minutes

internal object GradleBakeSupport : BuildToolBakeSupport {
    override val name = "gradle"

    private val markers = setOf("build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts", "gradlew")
    private val command = commandNaming("gradle")
    private val resolveGradleHome = BakeScript("gradle/resolve-gradle-home.sh", 1.minutes)

    override fun recognises(rootEntries: List<String>, testCommands: List<String>) =
        rootEntries.any { it in markers } || testCommands.any { command.containsMatchIn(it) }

    override val buildFile = Regex("""(build\.gradle(\.kts)?|settings\.gradle(\.kts)?|[\w-]*versions?\.toml|gradle\.properties|libs\.toml)$""")
    override val dependencyLines = listOf(
        Regex("""^\+\s*(implementation|api|testImplementation|testFixtures|compileOnly|runtimeOnly|ksp|kapt|annotationProcessor)\b"""),
        Regex("""^\+\s*[\w.-]+\s*=\s*["{]"""),
    )

    override val reportDirectories = listOf("*/build/test-results", "*/build/reports")
    override val outputTrees = listOf("*/build/*")
    override val stopCommands = listOf("gradle --stop")

    override suspend fun credentialFiles(bake: BakeSteps) =
        listOf("${gradleHome(bake)}/gradle.properties", "${bake.home}/.gradle/gradle.properties")

    override suspend fun runtimeState(bake: BakeSteps) = listOf("${gradleHome(bake)}/daemon", "${bake.home}/.gradle/daemon")

    /**
     * Forces every build offline, keeps Gradle from deleting the cache (every file of the image looks abandoned to
     * it), and keeps IntelliJ's classloader from writing a `classpath.index` that would hide classes added later.
     */
    override suspend fun beforeScrub(bake: BakeSteps) {
        for (initScript in listOf("offline.gradle", "zz-cache-freeze.gradle", "zz-ij-classpath-index.gradle")) {
            bake.install("gradle/files/$initScript", "${gradleHome(bake)}/init.d/$initScript")
        }
    }

    private suspend fun gradleHome(bake: BakeSteps) = bake.resolve(resolveGradleHome)
}
