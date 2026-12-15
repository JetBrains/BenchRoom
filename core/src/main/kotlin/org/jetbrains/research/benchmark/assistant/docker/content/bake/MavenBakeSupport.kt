package org.jetbrains.research.benchmark.assistant.docker.content.bake

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.util.createFileLogger
import kotlin.time.Duration.Companion.minutes

private val logger = LoggerFactory.createFileLogger()

internal object MavenBakeSupport : BuildToolBakeSupport {
    override val name = "maven"

    private val markers = setOf("pom.xml", "mvnw", ".mvn")
    private val command = commandNaming("mvn")
    private val countArtifacts = BakeScript("maven/count-artifacts.sh", 5.minutes)

    override fun recognises(rootEntries: List<String>, testCommands: List<String>) =
        rootEntries.any { it in markers } || testCommands.any { command.containsMatchIn(it) }

    override val buildFile = Regex("""pom\.xml$""")
    override val dependencyLines = listOf(Regex("""^\+\s*<(?:dependency|artifactId|version)>"""))

    override val reportDirectories = listOf("*/target/surefire-reports", "*/target/failsafe-reports", "*/target/site")
    override val outputTrees = listOf("*/target/*")

    // A surefire fork can outlive the Maven run that started it.
    override val stopCommands = listOf("pkill -f mvn")

    override val projectCredentialFiles = listOf(".mvn/settings.local.xml", ".mvn/settings.xml")

    override suspend fun credentialFiles(bake: BakeSteps) = listOf("${mavenHome(bake)}/settings.xml")

    /** Maven has no cache sweep to stop, so all that can make its image useless is a cache nothing warmed. */
    override suspend fun beforeScrub(bake: BakeSteps) {
        val (_, output) = bake.run(countArtifacts, mapOf("MAVEN_HOME" to mavenHome(bake)))
        val artifacts = output.trim().lines().lastOrNull()?.trim()?.toIntOrNull() ?: -1
        logger.info { "Maven local repository: $artifacts artefact(s)" }
        if (artifacts == 0) throw BakeFailedException("~/.m2/repository is empty: the image is not warm at all")
    }

    /** Maven reads offline mode from `~/.m2/settings.xml`, which the scrub removes for its credentials. */
    override suspend fun afterScrub(bake: BakeSteps) = bake.install("maven/files/settings.xml", "${mavenHome(bake)}/settings.xml")

    private fun mavenHome(bake: BakeSteps) = "${bake.home}/.m2"
}
