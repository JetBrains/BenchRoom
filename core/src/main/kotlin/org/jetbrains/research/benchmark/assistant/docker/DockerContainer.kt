package org.jetbrains.research.benchmark.assistant.docker

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.create
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.GitCredentialConfig
import org.jetbrains.research.benchmark.assistant.docker.action.ActionStep
import org.jetbrains.research.benchmark.assistant.docker.action.ContainerAction
import org.jetbrains.research.benchmark.assistant.docker.action.revertSteps
import org.jetbrains.research.benchmark.assistant.docker.action.steps
import org.jetbrains.research.benchmark.assistant.docker.action.trackedFilesQuery
import org.jetbrains.research.benchmark.assistant.tools.CommandResult
import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner.CommandResult as ProcessResult
import org.jetbrains.research.benchmark.assistant.util.getDockerHubUsername
import java.nio.file.Path
import java.util.Base64
import java.util.Collections

internal class PatchApplicationException(output: String) : Exception("Failed to apply patch: $output")

internal class ActionFailedException(action: ContainerAction, output: String) : Exception("$action failed: $output")

class DockerContainer(
    val containerService: DockerContainerService,
    val id: String,
    val baseImage: DockerImage,
) {

    private val recordedActions = Collections.synchronizedList(mutableListOf<ContainerAction>())
    val logger = LoggerFactory.create(DockerContainer::class)

    /** Everything done to this container, in order. */
    val actions: List<ContainerAction>
        get() = synchronized(recordedActions) { recordedActions.toList() }

    /**
     * Runs a standalone command and records it as a [ContainerAction.Run] in [actions], so that a generated
     * Dockerfile can replay it.
     *
     * @param command Shell command to run.
     * @param workingDirectory Directory for the command; defaults to the image's working directory.
     * @param silent Whether to log the command at debug level instead of info level.
     * @param env Environment variables passed to the command.
     * @return The command status and output.
     */
    suspend fun run(
        command: String,
        workingDirectory: String? = null,
        silent: Boolean = false,
        env: List<String> = emptyList(),
    ): CommandResult {
        val workDir = workingDirectory ?: baseImage.getWorkingDirectory()
        val startedAt = System.currentTimeMillis()
        return runWithoutRecord(command, workDir, silent, env).also { result ->
            recordedActions.add(ContainerAction.Run(command, workDir, result, startedAt, System.currentTimeMillis()))
        }
    }

    /**
     * Runs a command that must not reach [actions]: a query such as reading a file, or a replay of commands
     * that are already recorded.
     */
    suspend fun runWithoutRecord(
        command: String,
        workingDirectory: String? = null,
        silent: Boolean = false,
        env: List<String> = emptyList(),
    ): CommandResult = containerService.runCommandInContainer(
        container = this,
        command = command,
        workingDirectory = workingDirectory ?: baseImage.getWorkingDirectory(),
        silent = silent,
        env = env,
    )

    /**
     * Runs every step of [action] and records it. The steps all run, so that a later step can still clean up;
     * when one marked [ActionStep.mustSucceed] failed, [onFailure] decides what to throw from the first such step and
     * its result, and nothing is recorded.
     */
    private suspend fun perform(
        action: ContainerAction,
        onFailure: (CommandResult, ActionStep) -> Exception = { result, _ -> ActionFailedException(action, result.output) },
    ) {
        var failure: Pair<CommandResult, ActionStep>? = null
        for (step in action.steps()) {
            val env = step.gitCredential?.let { containerService.gitCredentialEnv(it) }.orEmpty()
            val result = runWithoutRecord(step.command, silent = step.silent, env = env)
            if (result.status == CommandResult.ExecutionStatus.Completed) continue
            if (step.mustSucceed && failure == null) failure = result to step
            // Only a warning: an optional step may end with a non-zero status on purpose (e.g. a post-clone script).
            else if (!step.mustSucceed && !step.silent) logger.warning { "${step.command} failed: ${result.output}" }
        }
        failure?.let { (result, step) -> throw onFailure(result, step) }
        recordedActions.add(action)
    }

    /** A container holds one project, so it is cloned once. */
    suspend fun cloneProject(repositoryUrl: String, commitHash: String, gitCredential: GitCredentialConfig? = null) {
        check(actions.none { it is ContainerAction.Clone }) { "Container $id already has a cloned project" }
        logger.info { "Cloning $repositoryUrl at revision $commitHash..." }
        perform(ContainerAction.Clone(repositoryUrl, commitHash, gitCredential)) { result, _ ->
            FailedToCloneProjectException(resultOutput = result.output)
        }
        logger.info { "Successfully cloned repository!" }
    }

    /**
     * For images that already contain the repository: fetch the commit from [repositoryUrl] only if the image lacks
     * it, then check it out.
     *
     * @throws CommitNotFetchableException when the commit is not in the image and every fetch failed
     */
    suspend fun checkoutProject(repositoryUrl: String, commitHash: String, gitCredential: GitCredentialConfig? = null) {
        check(actions.none { it is ContainerAction.Clone || it is ContainerAction.Checkout }) { "Container $id already has a checked out project" }
        logger.info { "Checking out $commitHash in the repository of the image..." }
        val checkout = ContainerAction.Checkout(commitHash, repositoryUrl, gitCredential)
        val fetch = checkout.steps().first()
        perform(checkout) { result, step ->
            if (step == fetch) CommitNotFetchableException(commitHash, repositoryUrl, gitCredential != null, result.output)
            else FailedToCloneProjectException("Failed to check out $commitHash", result.output)
        }
        logger.info { "Successfully checked out $commitHash!" }
    }

    /** Starts the inner Docker daemon of a Docker-in-Docker container. */
    suspend fun startDockerDaemon() {
        logger.info { "Starting the Docker daemon..." }
        perform(ContainerAction.StartDockerDaemon)
    }

    suspend fun runPostCloneScript(postCloneScript: Path) {
        logger.info { "Running post clone script..." }
        perform(ContainerAction.PostCloneScript(postCloneScript.toFile().readText().trimEnd()))
    }

    /**
     * Creates a snapshot of this container in a newly created docker image.
     * @return the resulting docker image
     */
    suspend fun commitToImage(repoTag: String): DockerImage {
        return containerService.commitToImage(containerId = id, repository = repoTag, tag = "latest")
    }

    /**
     * Applies a patch to the repository. Only a successful application is recorded: a failed one
     * rejects the task, so nothing later replays it.
     * @throws PatchApplicationException if the patch cannot be applied.
     */
    suspend fun applyPatch(patch: String, isTest: Boolean = false) {
        logger.info { "Applying ${if (isTest) "test" else "code"} patch!" }
        perform(ContainerAction.PatchApplication(patch, isTest)) { result, _ ->
            logger.warning { "Could not apply patch: ${result.status} - ${result.output}" }
            PatchApplicationException(result.output)
        }
    }

    /**
     * Reverts a set of file paths to their state in the latest commit (HEAD). This method handles
     * both tracked and untracked files: tracked files are restored to their HEAD state, and untracked
     * files are removed.
     */
    suspend fun revertFilesToHead(filePaths: Set<String>) {
        logger.info { "Reverting files to base commit..." }

        val files = filePaths.map { it.trim() }.filter { it.isNotEmpty() }
        if (files.isEmpty()) {
            logger.warning { "No files provided — nothing to revert" }
            return
        }

        // Ask git which of the provided paths are tracked (i.e., "known to git")
        // Using -z to safely handle spaces/newlines in paths.
        val trackedRaw = runWithoutRecord(trackedFilesQuery(files), silent = true).output
        val tracked = trackedRaw
            .split('\u0000')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        val action = ContainerAction.RevertFiles(files, tracked)

        val trackedFiles = files.filter { it in tracked }
        val untrackedFiles = files.filter { it !in tracked }
        logger.info {
            if (trackedFiles.isNotEmpty()) "Restoring tracked files: ${trackedFiles.joinToString(", ")}" else "No tracked files to restore"
        }
        logger.info {
            if (untrackedFiles.isNotEmpty()) "Cleaning untracked files: ${untrackedFiles.joinToString(", ")}" else "No untracked files to clean"
        }
        revertSteps(action).forEach { runWithoutRecord(it.command, silent = it.silent) }
        recordedActions.add(action)
    }

    /**
     * Retrieves all uncommitted changes (both tracked and untracked) in the project.
     * @return a list of uncommitted changes
     */
    suspend fun getUncommittedChanges(): String {
        val result = runWithoutRecord("git status --porcelain", silent = true)
        return result.output
    }

    suspend fun dockerLogin() {
        perform(ContainerAction.DockerLogin(dockerHubUsername = runCatching { getDockerHubUsername() }.getOrNull()))
    }

    /** Docker's health status of this container, or `null` when its image has no health check. */
    suspend fun healthStatus(): String? = containerService.healthStatus(this)

    suspend fun logs(tail: Int): String = containerService.containerLogs(this, tail)

    /** Runs [script] with bash, with stdout and stderr merged, without recording it. */
    suspend fun runScript(script: String): ProcessResult = containerService.runScriptInContainer(this, script)

    suspend fun remove() = containerService.removeContainer(this)
}

internal fun shQuote(s: String): String = "'" + s.replace("'", "'\"'\"'") + "'"

// Base64 avoids shell-quoting issues with arbitrary file content.
internal fun base64WriteCommand(path: String, content: String): String {
    val encoded = Base64.getEncoder().encodeToString(content.toByteArray(Charsets.UTF_8))
    return "printf '%s' '$encoded' | base64 -d > $path"
}
