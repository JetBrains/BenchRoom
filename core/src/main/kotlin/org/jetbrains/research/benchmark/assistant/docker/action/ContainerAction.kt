package org.jetbrains.research.benchmark.assistant.docker.action

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.GitCredentialConfig
import org.jetbrains.research.benchmark.assistant.tools.CommandResult

/**
 * Something done to a container, recorded in the order it happened. An action stores what was done,
 * not the shell commands: [steps] is the only place that turns an action into commands, both for
 * running it and for writing it into a Dockerfile.
 */
@Serializable
sealed interface ContainerAction {

    /** [gitCredential] is the login git gets for [repositoryUrl], by the names of its variables, if one applies. */
    @Serializable
    data class Clone(
        val repositoryUrl: String,
        val commitHash: String,
        val gitCredential: GitCredentialConfig? = null,
    ) : ContainerAction

    /**
     * Checks out [commitHash] in the repository the image already contains, fetching it from [repositoryUrl] only if
     * the image lacks it, with [gitCredential] as [Clone] does. [repositoryUrl] is the task's, chosen by the clone
     * method, as for a clone; a checkout recorded before it was stored (null) fetches from the image's `origin`.
     */
    @Serializable
    data class Checkout(
        val commitHash: String,
        val repositoryUrl: String? = null,
        val gitCredential: GitCredentialConfig? = null,
    ) : ContainerAction

    /** Starts the inner Docker daemon of a Docker-in-Docker container. */
    @Serializable
    data object StartDockerDaemon : ContainerAction

    /** [dockerHubUsername] is null when no Docker Hub user is configured. */
    @Serializable
    data class DockerLogin(val dockerHubUsername: String?) : ContainerAction

    @Serializable
    data class PostCloneScript(val content: String) : ContainerAction

    /**
     * A command run as is, by the agent or by the validation strategy. [result] is only kept while the
     * container runs: the agent and the validation strategy read it, and it is not persisted, because the output
     * of a test run can be large and nothing after them reads it.
     */
    @Serializable
    data class Run(
        val command: String,
        val workingDirectory: String,
        @Transient val result: CommandResult? = null,
        /** Epoch milliseconds (host clock) when the command started and finished. */
        val startedAtMillis: Long? = null,
        val finishedAtMillis: Long? = null,
    ) : ContainerAction

    @Serializable
    data class PatchApplication(val patch: String, val isTest: Boolean) : ContainerAction

    /**
     * Reverts [files] to HEAD. [trackedFiles] is what git reported as tracked when the action ran; it
     * decides which files are restored and which are deleted.
     */
    @Serializable
    data class RevertFiles(val files: List<String>, val trackedFiles: Set<String>) : ContainerAction
}

fun List<ContainerAction>.shellCommands(): List<String> = flatMap { it.shellCommands() }

/** The latest application of the test or code patch, which is the one the project ended up with. */
fun List<ContainerAction>.latestPatchApplication(isTest: Boolean): ContainerAction.PatchApplication? =
    filterIsInstance<ContainerAction.PatchApplication>().lastOrNull { it.isTest == isTest }

/** The commands that prepare a freshly cloned project, which the generated init script has to repeat. */
fun List<ContainerAction>.postCloneCommands(): List<String> =
    filter { it is ContainerAction.StartDockerDaemon || it is ContainerAction.PostCloneScript }.shellCommands()

/** The environment variables of the git credentials these actions fetch with: what a build of their Dockerfile needs as secrets. */
fun List<ContainerAction>.gitCredentialEnv(): List<String> = mapNotNull {
    when (it) {
        is ContainerAction.Clone -> it.gitCredential
        is ContainerAction.Checkout -> it.gitCredential
        else -> null
    }
}.flatMap { it.envNames }.distinct()

fun List<ContainerAction>.clone(): ContainerAction.Clone? =
    filterIsInstance<ContainerAction.Clone>().also { require(it.size <= 1) { "Expected at most one clone, got $it" } }.firstOrNull()
