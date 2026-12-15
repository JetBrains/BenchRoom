package org.jetbrains.research.benchmark.assistant.docker.content

import kotlinx.serialization.Serializable
import org.jetbrains.research.benchmark.assistant.util.Const
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.DockerImage
import org.jetbrains.research.benchmark.assistant.docker.action.ActionStep
import org.jetbrains.research.benchmark.assistant.docker.action.ContainerAction
import org.jetbrains.research.benchmark.assistant.docker.action.steps
import org.jetbrains.research.benchmark.assistant.docker.action.clone
import org.jetbrains.research.benchmark.assistant.docker.action.postCloneCommands
import org.jetbrains.research.benchmark.assistant.docker.action.shellCommands
import org.jetbrains.research.benchmark.assistant.docker.dockerHubLoginScript
import org.jetbrains.research.benchmark.assistant.docker.dockerLoadCacheScript
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidationRuntimeReport

/**
 * Assembles a Dockerfile string from a Docker image definition and the commands recorded during
 * an agent's execution session. Contains no Docker execution logic and no I/O beyond reading the
 * base-image Dockerfile, so it can be unit-tested without a running Docker daemon.
 */
class DockerfileContentGenerator(
    private val healthCheckPath: String = Const.Docker.DOCKER_HEALTH_CHECK_PATH,
    private val projectSetupInitiationPath: String = Const.Docker.DOCKER_INIT_SCRIPT_PATH,
) {

    /**
     * Generates a Dockerfile content based on the provided base image, the actions recorded in the
     * container, and an initialization script.
     *
     * @param baseImage The base Docker image to use for building the Dockerfile.
     * @param actions The actions recorded in the container the agent worked in.
     * @param initScript The initialization script to include in the Dockerfile.
     * @return A string representing the generated Dockerfile content.
     */
    suspend fun generate(
        baseImage: DockerImage,
        actions: List<ContainerAction>,
        initScript: String,
    ): GeneratedDockerfile {
        val lines = buildBaseLines(baseImage, actions)
        lines.addAll(wrapInInitScript(initScript, baseImage.getDockerFileContent().lastUser()))
        addHealthCheck(lines)
        lines.add("ENTRYPOINT [\"$projectSetupInitiationPath\"]")
        return GeneratedDockerfile(lines.joinToString("\n"), initScript, baseImage.isDockerInDocker)
    }

    /** Generates the Dockerfile that sets the project up the way [report]'s container did. */
    suspend fun generate(report: ExecutionValidationRuntimeReport): GeneratedDockerfile {
        val baseImage = report.baseImage.toDockerImage()
        val actions = report.actions
        val lines = buildBaseLines(baseImage, actions)
        val scriptContent = buildInitScriptContent(report, baseImage.isDockerInDocker)
        lines.addAll(wrapInInitScript(scriptContent, baseImage.getDockerFileContent().lastUser()))
        addHealthCheck(lines)
        lines.add("ENTRYPOINT [\"$projectSetupInitiationPath\"]")
        return GeneratedDockerfile(lines.joinToString("\n"), scriptContent, baseImage.isDockerInDocker)
    }

    private suspend fun buildBaseLines(
        baseImage: DockerImage,
        actions: List<ContainerAction>,
    ): MutableList<String> {
        val lines = mutableListOf(baseImage.getDockerFileContent())
        lines.add("SHELL [\"/bin/bash\", \"-c\"]")
        (actions.clone() ?: actions.filterIsInstance<ContainerAction.Checkout>().firstOrNull())?.let { checkout ->
            lines.addAll(checkout.steps().map { "RUN ${it.mounts()}${it.secretExports()}${it.command}" })
        }
        return lines
    }

    /**
     * A git credential is a secret mounted as a file of that one `RUN`, which [secretExports] turns into the variable
     * the command reads in the container too, so no layer keeps it. Not `env=`: it needs Dockerfile frontend 1.10,
     * which older Docker engines (some TeamCity agents) don't have built in. Optional, as the SSH mount is: the saved
     * Dockerfile is also built without secrets (quality gates, Harbor export), which works when the commit is already in
     * the image and otherwise fails at the fetch's login. `mode=0444`, since the build may run as the base image's user
     * that isn't root.
     */
    private fun ActionStep.mounts(): String = buildString {
        if (needsSshAgent) append("--mount=type=ssh ")
        gitCredential?.envNames?.forEach { append("--mount=type=secret,id=$it,mode=0444 ") }
    }

    /** `;`, not `&&`: the command may be `a || (b)`, which `&&` would split. */
    private fun ActionStep.secretExports(): String =
        gitCredential?.envNames?.joinToString("") { "export $it=\"\$(cat /run/secrets/$it 2>/dev/null)\"; " }.orEmpty()

    /** The init script goes to a root-owned directory: write it as root, then switch back to the base image's user. */
    private fun wrapInInitScript(content: String, baseUser: String?): List<String> = buildList {
        if (baseUser != null) add("USER root")
        add("RUN cat <<'SETTINGS' > $projectSetupInitiationPath")
        add(content)
        add("SETTINGS")
        add("RUN chmod +x $projectSetupInitiationPath")
        if (baseUser != null) {
            add("USER $baseUser")
            // Keep the Gradle cache writable by the image's configured user.
            add("RUN mkdir -p ~/.gradle")
        }
    }

    private fun addHealthCheck(
        lines: MutableList<String>,
    ){
        // Add a health check command. This will help to detect if the container is not ready to accept
        // new connections. Which is quite useful for using the image during validation and also in evaluation harness.
        lines.add(
            "HEALTHCHECK --interval=30s --timeout=3s --retries=60 " +
                    "CMD test -f \"$healthCheckPath\" || exit 1"
        )
    }

    private fun buildInitScriptContent(
        report: ExecutionValidationRuntimeReport,
        isDockerInDocker: Boolean = false,
    ): String {
        val testCommands = report.getTestCommands()
        val setupCommands = orderedSetupCommands(report.setupCommands, report.actions.shellCommands())

        val postCloneCommands = report.actions.postCloneCommands()
        val dockerLoginBlock = if (isDockerInDocker) listOf(dockerHubLoginScript) else emptyList()
        val dockerLoadCacheBlock = if (isDockerInDocker) listOf(dockerLoadCacheScript) else emptyList()
        val scriptBody =
            postCloneCommands +
            dockerLoginBlock +
            dockerLoadCacheBlock +
            setupCommands.filter { it !in testCommands }

        return listOf(
            "#!/bin/bash",
            "set -ex",
            scriptBody.joinToString("\n"),
            "touch $healthCheckPath",
            "exec \"\$@\"",
        ).joinToString("\n")
    }

    private fun orderedSetupCommands(
        reportedSetupCommands: Map<String, List<String>>,
        allExecutedCommands: List<String>,
    ): List<String> {
        val commandOrder = allExecutedCommands
            .withIndex()
            .associate { (index, cmd) -> cmd to index }
        val setupCommands = reportedSetupCommands.values.flatten()
        if (setupCommands.all { it in commandOrder }) {
            return setupCommands.sortedBy { commandOrder[it]!! }
        }
        val emptyKeyCommands = reportedSetupCommands[""] ?: emptyList()
        val otherCommands = reportedSetupCommands.filterKeys { it.isNotEmpty() }.values.flatten()
        return emptyKeyCommands + otherCommands
    }
}


/** The user set by the last `USER` instruction of a Dockerfile, or null if none (root). */
internal fun String.lastUser(): String? =
    lines().map { it.trim() }.lastOrNull { it.startsWith("USER ", ignoreCase = true) }
        ?.substringAfter(' ')?.trim()?.takeUnless { it == "root" || it == "0" }

internal fun ExecutionValidationRuntimeReport.getTestCommands(): List<String> =
    (this.failToPass.map { it.executionCommand } + this.passToPass.map { it.executionCommand }).filterNotNull()

@Serializable
data class GeneratedDockerfile(val dockerFileContent: String, val initScript: String?, val isDockerInDocker: Boolean) {
    companion object {
        fun fromDockerfileString(
            dockerFileContent: String,
            projectSetupInitiationPath: String = Const.Docker.DOCKER_INIT_SCRIPT_PATH,
        ): GeneratedDockerfile {
            val lines = dockerFileContent.lines()
            val startMarker = "RUN cat <<'SETTINGS' > $projectSetupInitiationPath"
            val startIndex = lines.indexOf(startMarker).takeIf { it >= 0 }
            val initScript = if (startIndex == null) {
                null
            } else {
                val endIndex = lines.subList(startIndex + 1, lines.size).indexOf("SETTINGS")
                    .takeIf { it >= 0 }?.let { startIndex + 1 + it }
                if (endIndex == null) null
                else lines.subList(startIndex + 1, endIndex).joinToString("\n")
            }
            return GeneratedDockerfile(
                dockerFileContent = dockerFileContent,
                initScript = initScript,
                isDockerInDocker = dockerFileContent.contains("dockerd-entrypoint.sh"),
            )
        }
    }
}
