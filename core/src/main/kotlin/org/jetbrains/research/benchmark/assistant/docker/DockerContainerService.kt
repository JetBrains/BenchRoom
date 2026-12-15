package org.jetbrains.research.benchmark.assistant.docker

import org.jetbrains.research.benchmark.assistant.common.logging.LoggerFactory
import org.jetbrains.research.benchmark.assistant.common.logging.BenchRoomLogger
import org.jetbrains.research.benchmark.assistant.common.logging.create
import com.github.dockerjava.api.DockerClient
import com.github.dockerjava.api.async.ResultCallback
import com.github.dockerjava.api.command.CreateContainerCmd
import com.github.dockerjava.api.command.ExecCreateCmdResponse
import com.github.dockerjava.api.exception.NotFoundException
import com.github.dockerjava.api.model.AccessMode
import com.github.dockerjava.api.model.AuthConfig
import com.github.dockerjava.api.model.Bind
import com.github.dockerjava.api.model.Container
import com.github.dockerjava.api.model.ContainerConfig
import com.github.dockerjava.api.model.Frame
import com.github.dockerjava.api.model.HostConfig
import com.github.dockerjava.api.model.PushResponseItem
import com.github.dockerjava.api.model.StreamType
import com.github.dockerjava.api.model.Volume
import com.github.dockerjava.core.DockerClientBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.jetbrains.research.benchmark.assistant.util.Const
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.GitCredentialConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.forUrl
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.research.benchmark.assistant.docker.content.Credentials
import org.jetbrains.research.benchmark.assistant.docker.ssh.SSHAgent
import org.jetbrains.research.benchmark.assistant.docker.ssh.SSHAgentImpl
import org.jetbrains.research.benchmark.assistant.tools.CommandResult
import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner
import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner.CommandResult as ProcessResult
import org.jetbrains.research.benchmark.assistant.util.getDockerHubToken
import org.jetbrains.research.benchmark.assistant.util.getDockerHubUsername
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.text.isNotEmpty
import kotlin.text.startsWith
import kotlin.text.trim
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/**
 * A service for managing Docker containers and executing commands within them.
 * This service supports only one container at a time
 * This class provides functionalities such as starting a new container with a specified project,
 * running commands inside a container, and automatically managing container lifecycle
 * (e.g., removing containers when necessary).
 *
 * @property dockerClient the underlying docker client to use for interacting with docker
 */
class DockerContainerService(
    private val dockerClient: DockerClient = createDockerClient(),
    private val containerServiceId: String = "${Const.Docker.DOCKER_CONTAINER_PREFIX}-service-${UUID.randomUUID()}",
    private val sshAgent: SSHAgent = SSHAgentImpl(),
    /** Where passed-through variables and git credentials are read from; tests give their own values. */
    private val hostEnvironment: (String) -> String? = System::getenv,
) {

    companion object {
        private val logger = LoggerFactory.create(DockerContainerService::class)

        internal const val SSH_AGENT_IN_CONTAINER = "/ssh-agent"

        // Image operations are short request and response calls, so they share one client.
        private val imageClient: DockerClient by lazy { createDockerClient() }

        internal fun createDockerClient(): DockerClient = DockerClientBuilder.getInstance().build()

        /**
         * The one `docker buildx build` invocation, used for the images containers start from and for
         * container B's image. The caller decides the flags, so each kind of image keeps its own rules.
         *
         * @return the exit code and the build output, with stdout and stderr merged
         */
        internal suspend fun runImageBuild(
            contextDirectory: Path,
            tag: String,
            forwardSshAgent: Boolean,
            load: Boolean,
            platform: String? = null,
            secrets: Map<String, String> = emptyMap(),
        ): ProcessResult {
            val command = buildList {
                addAll(listOf("docker", "buildx", "build"))
                if (platform != null) add("--platform=$platform")
                if (forwardSshAgent) addAll(listOf("--ssh", "default"))
                // `env=` makes the CLI read the value from its own environment, so it never shows on the process list.
                secrets.keys.forEach { addAll(listOf("--secret", "id=$it,env=$it")) }
                addAll(listOf("-t", tag))
                if (load) add("--load")
                add(contextDirectory.toAbsolutePath().toString())
            }
            return TerminalCommandRunner.runCommand(*command.toTypedArray(), redirectErrorStream = true, environment = secrets)
        }

        internal suspend fun imageExists(tag: String): Boolean = withContext(Dispatchers.IO) {
            imageClient.listImagesCmd().exec().any { it.repoTags.contains(tag) }
        }

        internal suspend fun imageWorkingDirectory(tag: String): String = imageConfig(tag).workingDir!!

        internal suspend fun imageConfig(tag: String): ContainerConfig = withContext(Dispatchers.IO) {
            imageClient.inspectImageCmd(tag).exec().config!!
        }

        internal suspend fun removeImage(tag: String): Unit = withContext(Dispatchers.IO) {
            try {
                imageClient.removeImageCmd(tag)
                    .withForce(true)
                    .exec()
            } catch (_: NotFoundException) {
                // This is ok, the image does not exist anyway
            }
        }

        /** Tags [localTag] as `[repository]:[remoteTag]` and pushes it with [authConfig]. */
        internal suspend fun pushImage(
            localTag: String,
            repository: String,
            remoteTag: String,
            authConfig: AuthConfig,
            timeout: Duration,
        ) = withContext(Dispatchers.IO) {
            createDockerClient().use { client ->
                client.tagImageCmd(localTag, repository, remoteTag).exec()
                pushImageToRemote(client, "$repository:$remoteTag", authConfig, timeout)
            }
        }

        /**
         * Pushes [remoteRef] and suspends until the push has finished.
         *
         * docker-java reports a push through callbacks, so the push is wrapped in
         * [suspendCancellableCoroutine]. The registry reports a rejected push as an error item in the
         * progress stream, not through [ResultCallback.onError], which only covers connection and
         * transport failures; both fail the push with a [RuntimeException]. Only the first outcome
         * counts, so the `cont.isActive` checks drop the events that arrive after it.
         *
         * If the push does not finish within [timeout], or the caller is cancelled, the callback is
         * closed, which ends the connection to the Docker daemon. A timeout fails the push with a
         * [RuntimeException] like any other failure, not with [kotlinx.coroutines.TimeoutCancellationException],
         * which callers would take for their own cancellation.
         *
         * @param remoteRef the full remote reference, `registry/repository/name:tag`
         */
        private suspend fun pushImageToRemote(
            client: DockerClient,
            remoteRef: String,
            authConfig: AuthConfig,
            timeout: Duration,
        ): Unit = withTimeoutOrNull(timeout) {
            logger.info { "🚀 Pushing image to $remoteRef" }
            suspendCancellableCoroutine<Unit> { cont ->
                val callback = object : ResultCallback.Adapter<PushResponseItem>() {
                    override fun onNext(item: PushResponseItem) {
                        if (item.isErrorIndicated && cont.isActive) {
                            val errorMessage = item.errorDetail?.message
                            val exception = RuntimeException("Push failed for $remoteRef: ${errorMessage.orEmpty()}")
                            cont.resumeWith(Result.failure(exception))
                        }
                        super.onNext(item)
                    }

                    override fun onError(t: Throwable) {
                        if (cont.isActive) {
                            cont.resumeWith(Result.failure(RuntimeException("Push failed for $remoteRef", t)))
                        }
                        super.onError(t)
                    }

                    override fun onComplete() {
                        if (cont.isActive) {
                            cont.resumeWith(Result.success(Unit))
                        }
                        super.onComplete()
                    }
                }

                client.pushImageCmd(remoteRef)
                    .withAuthConfig(authConfig)
                    .exec(callback)

                cont.invokeOnCancellation {
                    callback.close()
                }
            }
        } ?: throw RuntimeException("Push failed for $remoteRef: it did not finish within $timeout")

        /**
         * Removes all previous Docker containers managed by a container service.
         *
         * This function identifies containers with names that start with a specific prefix, as defined by
         * the application's constant for Docker container prefix. It retrieves all containers,
         * including stopped ones, and forcibly removes the identified containers from the Docker engine.
         *
         */
        fun removeAllPreviousContainers() {
            removeMatchingContainers { container ->
                container.names.any {
                    it.startsWith("/${Const.Docker.DOCKER_CONTAINER_PREFIX}")
                }
            }
        }

        private fun removeMatchingContainers(filter: (Container) -> Boolean) {
            val dockerClient = createDockerClient()
            val containers: List<Container> = dockerClient
                .listContainersCmd()
                .withShowAll(true) // show also stopped containers
                .exec()

            val matchingContainers = containers.filter(filter)
            for (container in matchingContainers) {
                logger.info { "Killing container: ${container.id} from image ${container.image}" }
                dockerClient.removeContainerCmd(container.id).withForce(true).exec()
            }
        }
    }

    init {
        // Register a JVM shutdown hook that always cleans up
        Runtime.getRuntime().addShutdownHook(Thread { runBlocking { removeOwnContainers() } })
    }

    /** The `NAME=value` pairs of [credential]'s variables on the host, for the one command that logs in with it. */
    internal fun gitCredentialEnv(credential: GitCredentialConfig): List<String> =
        credential.envNames.mapNotNull { name -> hostEnvironment(name)?.let { "$name=$it" } }

    /**
     * Starts a new Docker container and initializes it with a fresh project cloned from the specified repository.
     *
     * This function removes any running containers, creates and starts a new container, and clones the project
     * repository into the container. The created container remains active, allowing further operations such as
     * executing commands inside the container.
     *
     * @param repositoryUrl The URL of the repository to be cloned into the container. It must point to a valid
     *                      git repository accessible from the Docker container.
     * @param commitHash (optional) The specific commit to check out.
     * @throws DockerException If there is an issue during container creation, starting, or repository cloning.
     * @returns the created container
     */
    suspend fun startContainerWithNewProject(
        dockerConfig: DockerConfig,
        repositoryUrl: String,
        commitHash: String = ""
    ): DockerContainer = startContainerWithNewProject(dockerConfig.build(), repositoryUrl, commitHash)

    internal suspend fun startContainerWithNewProject(
        dockerConfig: DockerRuntimeConfig,
        repositoryUrl: String,
        commitHash: String = ""
    ): DockerContainer = withContext(Dispatchers.IO) {
        val gitCredential = dockerConfig.gitCredentials.forUrl(repositoryUrl)
        gitCredential?.let { credential ->
            val missing = credential.envNames.filter { hostEnvironment(it).isNullOrEmpty() }
            if (missing.isNotEmpty()) throw GitCredentialMissingException(credential.host, missing)
        }
        val container = createAndStartContainer(dockerConfig)
        if (dockerConfig.repositoryInImage) container.checkoutProject(repositoryUrl, commitHash, gitCredential)
        else container.cloneProject(repositoryUrl, commitHash, gitCredential)
        dockerConfig.postCloneScript?.let { container.runPostCloneScript(it) }
        if (dockerConfig.isDockerInDocker) container.dockerLogin()
        container
    }

    /**
     * Starts a new Docker container.
     *
     * This function creates and starts a new container, and clones the project
     * repository into the container. The created container remains active, allowing further operations such as
     * executing commands inside the container.
     *
     * @throws DockerException If there is an issue during container creation, starting, or repository cloning.
     * @returns the id of the created container
     */
    suspend fun createAndStartContainer(image: DockerImage): DockerContainer =
        createAndStartContainer(DockerRuntimeConfig(image))

    internal suspend fun createAndStartContainer(dockerConfig: DockerRuntimeConfig): DockerContainer {
        dockerConfig.image.build()
        val container = startContainer(dockerConfig.image, kind = "") {
            withTty(true)
                .addSSHAgentSocket()
                .let { command ->
                    if (dockerConfig.image.isDockerInDocker) command.addDockerInDockerConfig() else command
                }
                .addMounts(dockerConfig.mounts)
                .appendEnv(*dockerConfig.envPassthrough.mapNotNull { name -> hostEnvironment(name)?.let { "$name=$it" } }.toTypedArray())
        }
        if (dockerConfig.image.isDockerInDocker) {
            // The caller only gets the container once its daemon runs, so a failed or cancelled start removes it here.
            try {
                container.startDockerDaemon()
            } catch (e: Throwable) {
                withContext(NonCancellable + Dispatchers.IO) { removeContainerIfExists(container.id) }
                throw e
            }
        }
        return container
    }

    /**
     * Creates and starts a container from [image], named like every container of this service so that
     * [removeOwnContainers] finds it. If starting it fails or is cancelled, it is removed by that name, because its
     * ID may never have come back.
     */
    private suspend fun startContainer(
        image: DockerImage,
        kind: String,
        configure: suspend CreateContainerCmd.() -> CreateContainerCmd,
    ): DockerContainer {
        val name = generateContainerName()
        try {
            return withContext(Dispatchers.IO) {
                val id = dockerClient.createContainerCmd(image.tag).withName(name).configure().exec().id
                    ?: throw FailedToCreateDockerContainerException()
                dockerClient.startContainerCmd(id).exec()
                logger.info { "🚀 Started ${kind}container: $id" }
                DockerContainer(this@DockerContainerService, id, image)
            }
        } catch (e: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { removeContainerIfExists(name) }
            throw e
        }
    }

    private suspend fun CreateContainerCmd.addSSHAgentSocket(): CreateContainerCmd {
        if (sshAgent.isUnavailable()) return this

        val sshAgentSocket = sshAgent.getSocket()
        // Path inside the container
        val sshAgentPath = "/ssh-agent"

        return this
            .appendEnv("SSH_AUTH_SOCK=$sshAgentPath")
            .appendHostConfig {
                appendBinds(Bind(sshAgentSocket, Volume(sshAgentPath)))
            }
    }

    /**
     * Adds custom mounts from the docker configuration to the container.
     *
     * @param mounts The mount mappings to be applied
     * @return The updated CreateContainerCmd instance with mounts applied
     */
    private fun CreateContainerCmd.addMounts(mounts: Map<String, String>): CreateContainerCmd {
        if (mounts.isEmpty()) return this

        val binds = mounts.map { (hostPath, containerPath) ->
            Bind(hostPath, Volume(containerPath))
        }.toTypedArray()

        return this.appendHostConfig {
            appendBinds(*binds)
        }
    }

    /**
     * Configures a Docker container for Docker-in-Docker (DinD) functionality.
     *
     * This method prepares a temporary file to securely store the Docker Hub token,
     * sets the necessary environment variables for DinD, and updates the container's
     * host configuration, including privileges and bind mounts. The temporary token
     * file is marked for deletion upon application exit to ensure security.
     *
     * @return The updated `CreateContainerCmd` instance with the Docker-in-Docker configuration applied.
     */
    private fun CreateContainerCmd.addDockerInDockerConfig(): CreateContainerCmd {
        // Create temp file + write token
        val tokenPath: Path = Files.createTempFile("dockerhub-", ".token")
        Files.writeString(tokenPath, getDockerHubToken())
        Files.setPosixFilePermissions(
            tokenPath,
            setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
        )
        tokenPath.toFile().deleteOnExit()

        return this
            .appendEnv(
                // This ensures we are interacting with the local docker daemon and do not expect to use it remotely
            "DOCKER_TLS_CERTDIR=",
                "DOCKERHUB_USERNAME=${getDockerHubUsername()}"
            )
            .appendHostConfig {
                withInit(true)
                withPrivileged(true)
                    .appendBinds(
                        Bind(
                            tokenPath.toAbsolutePath().toString(),
                            Volume("/run/secrets/dockerhub_token"),
                            AccessMode.ro
                        )
                    )
            }
    }

    private inline fun CreateContainerCmd.appendHostConfig(
        block: HostConfig.() -> Unit
    ): CreateContainerCmd = apply {
        val hc = this.hostConfig ?: HostConfig.newHostConfig().also {
            withHostConfig(it)
        }
        hc.block()
    }

    private fun CreateContainerCmd.appendEnv(vararg newEnv: String): CreateContainerCmd = apply {
        val existing = this.env?.toList().orEmpty()
        val merged = existing + newEnv
        this.withEnv(merged)
    }

    private fun HostConfig.appendBinds(vararg binds: Bind): HostConfig {
        return this.withBinds(this.binds.toList() + binds)
    }


    /**
     * Executes a given command inside a running Docker container. This method uses the defined
     * Docker client to launch the command in the container identified by its ID. The command's
     * output, both standard output and error, is captured and processed.
     *
     * @param command The command to be executed inside the Docker container. It should be in a format
     *                acceptable for execution in a shell or terminal environment.
     * @param workingDirectory The working directory inside the container where the command will be executed.
     *                         Defaults to a predefined constant path in the container.
     * @param silent Enable this if you want the command not to be logged on info level.
     * @return A `CommandResult` object encapsulating the status and output of the executed command.
     *         The command status may indicate success, warning, or error based on the output.
     */
    suspend fun runCommandInContainer(
        container: DockerContainer,
        command: String,
        workingDirectory: String,
        silent: Boolean,
        env: List<String> = emptyList(),
    ): CommandResult = withContext(Dispatchers.IO) {
        val execCmd = createRunCommand(container.id, workingDirectory, command, env)
        val stdout = StringBuilder()
        val stderr = StringBuilder()

        val stdCollector = StdCollector(stdout, stderr, logger)

        if (silent) {
            logger.debug { "⚡Executing command: $command" }
        } else {
            logger.info { "⚡Executing command: $command" }
        }

        val callback = dockerClient.execStartCmd(execCmd.id)
            .withDetach(false)
            .exec(stdCollector)


        callback.awaitCompletionCancellable()

        stdCollector.close()
        val exitCode = dockerClient.inspectExecCmd(execCmd.id).exec().exitCodeLong
        createCommandResult(stdout, stderr, command, exitCode)
    }

    private suspend fun createRunCommand(
        containerId: String,
        workingDirectory: String,
        command: String,
        env: List<String> = emptyList(),
    ): ExecCreateCmdResponse = withContext(Dispatchers.IO) {
        dockerClient
            .execCreateCmd(containerId)
            .withAttachStdout(true)
            .withAttachStderr(true)
            .withTty(false)
            .withWorkingDir(workingDirectory)
            .withCmd("bash", "-c", command)
            .apply { if (env.isNotEmpty()) withEnv(env) }
            .exec()
    }

    /**
     * Creates a `CommandResult` based on the provided command execution details.
     *
     * @param stdout The standard output of the executed command, stored as a `StringBuilder`.
     * @param stderr The standard error output of the executed command, stored as a `StringBuilder`.
     * @param command The command that was executed.
     *                 if it exceeds a predefined limit.
     * @param exitCode The exit code of the executed command, where a non-zero value indicates
     *                 a warning or error status.
     * @return A `CommandResult` object encapsulating the final execution status and processed output.
     */
    private fun createCommandResult(
        stdout: StringBuilder,
        stderr: StringBuilder,
        command: String,
        exitCode: Long
    ): CommandResult {
        val completeOutput = stdout.toString() + "\n" + stderr.toString()

        val status = if (exitCode != 0L) {
            CommandResult.ExecutionStatus.Error("")
        } else CommandResult.ExecutionStatus.Completed

        logger.debug { "command $command is finished with status $status" }

        return CommandResult(
            status = status,
            output = completeOutput.trim()
        )
    }

    suspend fun removeOwnContainers() = withContext(Dispatchers.IO) {
        removeMatchingContainers { container ->
            container.names.any {
                it.startsWith("/$containerServiceId")
            }
        }
    }

    private fun generateContainerName(): String {
        return "$containerServiceId-container-${UUID.randomUUID()}"
    }

    /**
     * Commits through the CLI, because docker-java's commit cannot set an entrypoint. With [entrypoint], the
     * image gets it back as its entrypoint and `tail -f /dev/null` as its command: the bake's container runs with
     * its entrypoint replaced. [changes] are further `--change` instructions, such as an `ENV` line.
     */
    suspend fun commitToImage(
        containerId: String,
        repository: String,
        tag: String,
        entrypoint: String? = null,
        timeout: Duration = 1.hours,
        changes: List<String> = emptyList(),
    ): DockerImage {
        val changeArguments = (
            entrypoint?.let { listOf("""ENTRYPOINT ["$it"]""", """CMD ["tail", "-f", "/dev/null"]""") }.orEmpty() + changes
            ).flatMap { listOf("--change", it) }
        val result = withContext(Dispatchers.IO) {
            withTimeoutOrNull(timeout) {
                TerminalCommandRunner.runCommand(
                    "docker", "commit", *changeArguments.toTypedArray(), containerId, "$repository:$tag",
                    redirectErrorStream = true,
                )
            }
        } ?: error("Committing container $containerId did not finish within $timeout")
        check(result.exitCode == 0) { "Committing container $containerId failed: ${result.output.trim()}" }
        return DockerImage.fromTag("$repository:$tag")
    }

    /**
     * Builds the image of a generated Dockerfile with BuildKit, which `RUN --mount=type=ssh` needs and
     * docker-java's build API does not provide. The SSH agent is forwarded whenever `SSH_AUTH_SOCK` is
     * set, even without loaded keys, so the mount exists for repositories cloned over HTTP as well.
     *
     * @param secretEnv the host environment variables the Dockerfile mounts as secrets (`RUN --mount=type=secret`):
     *   the git credentials its clone or checkout fetches with. Only these are handed to the build, whatever else the
     *   Dockerfile asks for; one missing on the host fails the build at its mount.
     * @return the exit code and the build output, with stdout and stderr merged
     */
    suspend fun buildImage(dockerfileContent: String, tag: String, secretEnv: List<String> = emptyList()): ProcessResult = withContext(Dispatchers.IO) {
        val buildContext = Files.createTempDirectory("dynamic-validation-dir-")
        try {
            Files.writeString(buildContext.resolve("Dockerfile"), dockerfileContent)
            val secrets = secretEnv.mapNotNull { name -> hostEnvironment(name)?.let { name to it } }.toMap()
            val result = runImageBuild(buildContext, tag, forwardSshAgent = hostSshAuthSocket() != null, load = false, secrets = secrets)
            // A failed build's output ends up in the repairer's prompt; this first line names the image.
            result.copy(output = "Creating docker image: $tag\n${result.output}")
        } finally {
            buildContext.toFile().deleteRecursively()
        }
    }

    /** Starts a container from an image built by [buildImage] for execution validation. */
    suspend fun startValidationContainer(imageTag: String): DockerContainer {
        return startContainer(DockerImage.fromTag(imageTag), kind = "validation ") {
            withCmd("tail", "-f", "/dev/null")
                .withEnv(validationContainerEnv())
                .withHostConfig(HostConfig.newHostConfig().withPrivileged(true).withBinds(validationContainerBinds()))
        }
    }

    /**
     * Starts the bake's container privileged, with the host's SSH agent mounted,
     * and the image's entrypoint replaced by a shell that only keeps the container alive. No credentials are
     * passed, so none end up in the committed image's environment; [startEntrypoint] runs the init script
     * with them afterwards.
     */
    suspend fun startBakeContainer(imageTag: String): DockerContainer {
        val sshAgent = bakeSshAgentSocket()
        return startContainer(DockerImage.fromTag(imageTag), kind = "bake ") {
            withEntrypoint("/bin/bash")
                .withCmd("-c", "tail -f /dev/null")
                .withHostConfig(
                    HostConfig.newHostConfig()
                        .withPrivileged(true)
                        .withBinds(listOfNotNull(sshAgent?.let { Bind(it, Volume(SSH_AGENT_IN_CONTAINER)) }))
                )
        }
    }

    /**
     * Runs [entrypoint] in the background, with [env] set only for that process.
     * Its output goes to the log while it runs; whether it finished is up to the caller to check.
     */
    suspend fun startEntrypoint(container: DockerContainer, entrypoint: String, env: Map<String, String>) =
        withContext(Dispatchers.IO) {
            val exec = dockerClient.execCreateCmd(container.id)
                .withAttachStdout(true)
                .withAttachStderr(true)
                .withTty(false)
                .withEnv(env.map { (key, value) -> "$key=$value" } + "SSH_AUTH_SOCK=$SSH_AGENT_IN_CONTAINER")
                .withCmd("/bin/bash", "-c", "$entrypoint; tail -f /dev/null")
                .exec()
            dockerClient.execStartCmd(exec.id).withDetach(false).exec(object : ResultCallback.Adapter<Frame>() {
                override fun onNext(frame: Frame) {
                    logger.info { "    [log] ${String(frame.payload, StandardCharsets.UTF_8).trimEnd()}" }
                }
            })
        }

    private fun hostSshAuthSocket(): String? = System.getenv("SSH_AUTH_SOCK")?.takeIf { it.isNotEmpty() }

    private suspend fun bakeSshAgentSocket(): String? =
        sshAgent.socketToMount(isDockerDesktop()).also {
            if (it == null) logger.warning { "No SSH agent found on the host; an init script that clones over SSH will fail" }
        }

    private suspend fun isDockerDesktop(): Boolean = withContext(Dispatchers.IO) {
        runCatching { dockerClient.infoCmd().exec().operatingSystem.orEmpty().contains("Docker Desktop") }.getOrDefault(false)
    }

    private fun validationContainerEnv(): List<String> = buildList {
        if (hostSshAuthSocket() != null) add("SSH_AUTH_SOCK=$SSH_AGENT_IN_CONTAINER")
        val token = runCatching { getDockerHubToken() }.getOrNull()?.takeIf { it.isNotEmpty() }
        val username = runCatching { getDockerHubUsername() }.getOrNull()?.takeIf { it.isNotEmpty() }
        if (token != null && username != null) {
            add("${Credentials.DOCKER_HUB_TOKEN.name}=$token")
            add("${Credentials.DOCKER_HUB_USERNAME.name}=$username")
        }
        add("DOCKER_HOST=unix:///var/run/docker.sock")
    }

    private suspend fun validationContainerBinds(): List<Bind> = buildList {
        hostSshAuthSocket()?.let { add(Bind(it, Volume(SSH_AGENT_IN_CONTAINER))) }
    }

    /** How [runScriptInContainer] hands a script to bash. */
    enum class Shell {
        /** `bash -lc <script>`, so profile scripts such as SDKMAN's are loaded, as the validation container runs its commands. */
        LOGIN,

        /**
         * The script piped into a plain `bash`, as the bake's container runs its commands. The script is then not on bash's
         * command line, where `pkill -f mvn` in the credential scrub would match, and kill, the shell running it.
         * Through the CLI's `docker exec -i`, because docker-java's transport cannot attach stdin.
         */
        STDIN,
    }

    /**
     * Runs [script] in the image's working directory. Unlike [runCommandInContainer], stdout and stderr are
     * merged in the order they arrive and the exit code is kept: the validation container's test output is
     * classified in that form.
     */
    suspend fun runScriptInContainer(
        container: DockerContainer,
        script: String,
        shell: Shell = Shell.LOGIN,
        env: Map<String, String> = emptyMap(),
        user: String? = null,
    ): ProcessResult {
        if (shell == Shell.STDIN) {
            // `-e KEY` without a value makes the CLI read it from its own environment, so a credential passed
            // here never shows on the host's process list.
            val envArgs = env.keys.flatMap { listOf("-e", it) }
            val userArgs = user?.let { listOf("-u", it) }.orEmpty()
            return TerminalCommandRunner.runCommand(
                "docker", "exec", "-i", *userArgs.toTypedArray(), *envArgs.toTypedArray(), container.id, "bash",
                redirectErrorStream = true,
                input = script,
                environment = env,
            )
        }
        return withContext(Dispatchers.IO) {
            val exec = dockerClient.execCreateCmd(container.id)
                .withAttachStdout(true)
                .withAttachStderr(true)
                .withTty(false)
                .withEnv(env.map { (key, value) -> "$key=$value" })
                .withCmd("bash", "-lc", script)
                .apply { user?.let { withUser(it) } }
                .exec()
            val collector = MergedOutputCollector()
            dockerClient.execStartCmd(exec.id).withDetach(false).exec(collector).awaitCompletionCancellable()
            collector.close()
            val exitCode = dockerClient.inspectExecCmd(exec.id).exec().exitCodeLong?.toInt() ?: -1
            ProcessResult(exitCode, collector.output())
        }
    }

    /** Writes [content] to [path] in the container, creating its directory, by streaming it into `cat`. */
    suspend fun writeFileInContainer(container: DockerContainer, path: String, content: String) {
        val result = TerminalCommandRunner.runCommand(
            "docker", "exec", "-i", container.id, "sh", "-c", "mkdir -p \"$(dirname \"$1\")\" && cat > \"$1\"", "sh", path,
            redirectErrorStream = true,
            input = content,
        )
        check(result.exitCode == 0) { "Writing $path in container ${container.id} failed: ${result.output.trim()}" }
    }

    /** The container's health check status, such as `starting`, `healthy` or `unhealthy`. */
    suspend fun healthStatus(container: DockerContainer): String? = withContext(Dispatchers.IO) {
        dockerClient.inspectContainerCmd(container.id).exec().state?.health?.status
    }

    suspend fun containerLogs(container: DockerContainer, tail: Int): String = withContext(Dispatchers.IO) {
        val collector = MergedOutputCollector()
        dockerClient.logContainerCmd(container.id)
            .withStdOut(true)
            .withStdErr(true)
            .withTail(tail)
            .exec(collector)
            .awaitCompletionCancellable()
        collector.output()
    }

    suspend fun removeContainer(container: DockerContainer) = withContext(Dispatchers.IO) {
        removeContainerIfExists(container.id)
    }

    private fun removeContainerIfExists(idOrName: String) {
        try {
            dockerClient.removeContainerCmd(idOrName).withForce(true).exec()
        } catch (_: NotFoundException) {
            // Already gone, for example removed by a health check failure or never created.
        }
    }

    internal class StdCollector(
        private val stdout: StringBuilder,
        private val stderr: StringBuilder,
        private val logger: BenchRoomLogger
    ): ResultCallback.Adapter<Frame>() {
        // Bytes of each stream's unfinished line. Lines are cut at the newline byte, which never occurs
        // inside a multi-byte UTF-8 character, so every decoded piece is complete even when a character
        // is split across frames.
        private val stdoutBuffer = ByteArrayOutputStream()
        private val stderrBuffer = ByteArrayOutputStream()

        override fun onNext(frame: Frame) {
            when (frame.streamType) {
                StreamType.STDOUT -> appendCompleteLines(frame.payload, stdoutBuffer, stdout)
                StreamType.STDERR -> appendCompleteLines(frame.payload, stderrBuffer, stderr)
                else -> {}
            }
        }

        override fun onComplete() {
            appendRemainder(stdoutBuffer, stdout)
            appendRemainder(stderrBuffer, stderr)
            super.onComplete()
        }

        private fun appendCompleteLines(payload: ByteArray, buffer: ByteArrayOutputStream, target: StringBuilder) {
            buffer.write(payload)
            val bytes = buffer.toByteArray()
            val lastNewline = bytes.lastIndexOf('\n'.code.toByte())
            if (lastNewline < 0) return
            val completeLines = String(bytes, 0, lastNewline + 1, StandardCharsets.UTF_8)
            target.append(completeLines)
            completeLines.removeSuffix("\n").split("\n").forEach { line -> logger.debug { line } }
            buffer.reset()
            buffer.write(bytes, lastNewline + 1, bytes.size - lastNewline - 1)
        }

        private fun appendRemainder(buffer: ByteArrayOutputStream, target: StringBuilder) {
            if (buffer.size() == 0) return
            val remainder = buffer.toString(StandardCharsets.UTF_8)
            target.append(remainder)
            logger.debug { remainder }
        }

    }
}

/** Waits for the callback to complete, and closes it when the calling coroutine is cancelled. */
private suspend fun ResultCallback.Adapter<*>.awaitCompletionCancellable() {
    currentCoroutineContext().job.invokeOnCompletion { cause ->
        if (cause is CancellationException) {
            close()
        }
    }

    // Run the awaitCompletion in an interruptable way
    withContext(Dispatchers.IO) {
        runInterruptible {
            awaitCompletion()
        }
    }
}

/**
 * Collects stdout and stderr as one stream, keeping the bytes in the order they arrive and decoding
 * them once at the end, so a line split across frames stays in place and a multi-byte character split
 * across frames stays intact.
 */
internal class MergedOutputCollector : ResultCallback.Adapter<Frame>() {
    private val bytes = ByteArrayOutputStream()

    override fun onNext(frame: Frame) {
        if (frame.streamType == StreamType.STDOUT || frame.streamType == StreamType.STDERR) {
            synchronized(bytes) { bytes.write(frame.payload) }
        }
    }

    fun output(): String = synchronized(bytes) { bytes.toString(StandardCharsets.UTF_8) }
}
