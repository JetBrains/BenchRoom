package org.jetbrains.research.benchmark.assistant.docker.content.bake

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService.Companion.SSH_AGENT_IN_CONTAINER
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.util.createFileLogger

private val logger = LoggerFactory.createFileLogger()

/**
 * Selects the build tools once, before the warm-up, which can add build files of its own (a `pom.xml` in a Gradle
 * project would otherwise fail the bake on its empty Maven repository).
 */
internal suspend fun detectBuildTools(bake: BakeSteps, task: SWETask): Set<BuildToolBakeSupport> {
    val rootEntries = bake.run(CommonScripts.listProjectRoot).second.trim().lines()
    val testCommands = (task.tests.failToPass + task.tests.passToPass).mapNotNull { it.executionCommand }
    return selectBuildTools(rootEntries, testCommands)
        .also { tools -> logger.info { "Build tools: ${tools.joinToString { it.name }}" } }
}

/**
 * The dependency lines a test patch adds to a build file of Gradle, Maven or another of the selected [tools]. Such a
 * task needs an artifact the base commit never resolves, so it cannot be graded offline. Reported only: pre-caching an
 * artifact nothing references would point straight at the hidden test.
 */
internal fun dependenciesAddedBy(testPatch: String, tools: Set<BuildToolBakeSupport> = emptySet()): List<String> {
    val reporting = (fallbackBuildTools + tools).toList()
    val added = mutableListOf<String>()
    var tool: BuildToolBakeSupport? = null
    for (line in testPatch.lines()) {
        if (line.startsWith("diff --git")) {
            val file = line.split(Regex("\\s+")).last()
            tool = reporting.firstOrNull { it.buildFile.containsMatchIn(file) }
        } else if (tool != null && tool.dependencyLines.any { it.containsMatchIn(line) }) {
            added += line.trim()
        }
    }
    return added
}

/**
 * Runs in the bake's container after the warm-up and before the commit: report, keep the Docker-in-Docker cache, delete what
 * has no warmth value, let each build tool make its build durable offline, and scrub the credentials.
 *
 * @param tools the build tools [detectBuildTools] selected before the warm-up
 * @param dockerInDocker whether the image runs its own Docker daemon
 * @param healthCheckPath the init script's marker, removed so that only the next start brings it back
 * @throws BakeFailedException
 */
internal suspend fun prepareForCommit(
    bake: BakeSteps,
    task: SWETask,
    tools: Set<BuildToolBakeSupport>,
    dockerInDocker: Boolean,
    healthCheckPath: String,
) {
    val dependencies = dependenciesAddedBy(task.codeChange.testPatch, tools)
    if (dependencies.isEmpty()) {
        logger.info { "No test patch dependency additions; the task should be gradeable offline" }
    } else {
        logger.warning {
            "This task cannot be graded offline, its test patch adds a dependency; label it requires_network:\n" +
                dependencies.take(4).joinToString("\n") { "  $it" }
        }
    }

    if (dockerInDocker) DockerInDockerBake.beforeScrub(bake)

    bake.mustPass(
        CommonScripts.deleteTestReports,
        mapOf(
            "REPORT_DIRECTORIES" to tools.flatMap { it.reportDirectories }.joinToString("\n"),
            "OUTPUT_TREES" to tools.flatMap { it.outputTrees }.joinToString("\n"),
        ),
    )
    bake.mustPass(CommonScripts.deleteClasspathIndex)
    for (tool in tools) tool.beforeScrub(bake)

    bake.run(CommonScripts.reportTreeChanges)

    // The credential scrub. The tree is not reverted: no patch was applied, and setup output in it is kept.
    // Every stop command tolerates failure, so a non-zero exit means the shell itself was killed.
    val stopCommands = tools.flatMap { it.stopCommands } + if (dockerInDocker) DockerInDockerBake.stopCommands else emptyList()
    bake.mustPass(CommonScripts.stopProcesses, mapOf("STOP_COMMANDS" to stopCommands.joinToString("\n")))
    // Credentials are removed for every build tool, selected or not: an init script or the agent can leave a
    // Maven settings.xml in a Gradle project, and removing a file that is not there costs nothing.
    bake.mustPass(
        CommonScripts.removeGeneratedCredentialFiles,
        mapOf("PROJECT_CREDENTIAL_FILES" to buildToolBakeSupports.flatMap { it.projectCredentialFiles }.joinToString("\n")),
    )
    if (dockerInDocker) DockerInDockerBake.logOut(bake)
    val credentialFiles = homeCredentialFiles(bake.home) + buildToolBakeSupports.flatMap { it.credentialFiles(bake) }
    bake.removePaths(credentialFiles, required = true)
    val runtimeState = buildList {
        tools.flatMapTo(this) { it.runtimeState(bake) }
        if (dockerInDocker) addAll(DockerInDockerBake.runtimeState)
        add(SSH_AGENT_IN_CONTAINER)
        add(healthCheckPath)
    }
    bake.removePaths(runtimeState, required = false)
    bake.run(CommonScripts.removeTemporaryLogs)

    for (tool in tools) tool.afterScrub(bake)
}

/** Credential files the init script or any build can leave behind, whatever the build tool. */
private fun homeCredentialFiles(home: String) = listOf(
    "$home/.gradle/gradle.properties",
    "$home/.docker/config.json", "$home/.netrc", "$home/.ssh", "$home/.bash_history",
    "$home/.npmrc", "$home/.yarnrc", "$home/.yarnrc.yml", "$home/.config/pip/pip.conf",
)

/** Where Harbor writes the agent's and the verifier's logs, its artifacts, the tests and the solution at grading. */
internal val harborDirectories = listOf("/logs", "/logs/agent", "/logs/verifier", "/logs/artifacts", "/tests", "/solution")

/**
 * Creates [harborDirectories] owned by the image's user, as root, and checks that user can write into them: Harbor
 * runs as the image's user, who cannot create them when it is not root. @throws BakeFailedException
 */
internal suspend fun prepareHarborDirectories(bake: BakeSteps) {
    val owner = bake.resolve(CommonScripts.resolveUserIds)
    val directories = mapOf("HARBOR_DIRECTORIES" to harborDirectories.joinToString("\n"))
    bake.mustPass(CommonScripts.prepareHarborDirectories, directories + ("OWNER" to owner), user = "root")
    bake.mustPass(CommonScripts.checkHarborDirectories, directories)
}
