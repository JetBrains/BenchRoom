package org.jetbrains.research.benchmark.assistant.docker

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.DOCKER_TEST_TIMEOUT
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgent
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.ExecutionValidationAgentResult
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.InMemoryValidationMemory
import org.jetbrains.research.benchmark.assistant.agent.micro.execution.RejectionReason
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.CloneMethod
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.DockerConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ExecutionValidationConfig
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.GitCredentialConfig
import org.jetbrains.research.benchmark.assistant.docker.action.ContainerAction
import org.jetbrains.research.benchmark.assistant.docker.action.git
import org.jetbrains.research.benchmark.assistant.docker.action.gitCredentialEnv
import org.jetbrains.research.benchmark.assistant.docker.content.DockerfileContentGenerator
import org.jetbrains.research.benchmark.assistant.docker.ssh.UnavailableSSHAgent
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidationResult
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidator
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyRepositoryBuilder
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyTaskBuilder
import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.TestInstance
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds

/**
 * A task whose base commit is newer than its image (F3): the image holds the repository at its first commit, the
 * server gets a second one afterwards, and the checkout has to fetch it, over HTTPS with the preset's git credential or
 * over SSH with a key, as `clone_method` says. The server, the project and the presets are in `git-transport/`; the
 * server is reached by its address on Docker's default bridge, so no external repository is involved.
 *
 * SSH uses a throwaway key of the server image, mounted where ssh looks for it, not the host's SSH agent: the agent's
 * forwarding is the same as before, and the test must not depend on the developer's keys.
 *
 * Needs a daemon that shares the pipeline machine's file system (local, or Docker Desktop) for the SSH case with the
 * key: the key is a host-path bind mount, which a remote daemon (`DOCKER_HOST`) cannot resolve. The other cases pass on
 * a remote daemon too: the credential travels as the git command's environment and as build secret, not as a file.
 */
@Tag("docker")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GitTransportCheckoutTest {
    private val runId = UUID.randomUUID().toString().take(8)
    private val serverName = "git-transport-server-$runId"
    private val repositoryImage = "git-transport-repository-$runId"
    private val projectImage = "git-transport-project-$runId:latest"
    private val cloneImage = "git-transport-clone-$runId:latest"
    private val builtImages = mutableListOf<String>()
    private val workDirectory: Path = Files.createTempDirectory("git-transport-")
    private val services = mutableListOf<DockerContainerService>()
    private val json = Json { ignoreUnknownKeys = true }

    private lateinit var server: String
    private lateinit var firstCommit: String
    private lateinit var newCommit: String
    private lateinit var sshKey: Path

    private val credentialEnv = mapOf(USER_ENV to "benchroom", TOKEN_ENV to TOKEN)
    private val httpsUrl get() = "https://$server:8443/git/project.git"
    private val sshUrl get() = "ssh://git@$server/srv/git/project.git"

    @BeforeAll
    fun startServerAndBakeProjectImage(): Unit = runBlocking {
        DockerImage.fromDockerfile(tag = SERVER_IMAGE, dockerfilePath = resource("server")).build()
        docker("run", "-d", "--name", serverName, SERVER_IMAGE)
        server = docker("inspect", "-f", "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}", serverName)
        awaitServer()
        firstCommit = docker("exec", serverName, "git", "-C", "/srv/work", "rev-parse", "HEAD")
        sshKey = workDirectory.resolve("id_ed25519")
        sshKey.writeText(docker("exec", serverName, "cat", "/srv/keys/client") + "\n")
        Files.setPosixFilePermissions(sshKey, PosixFilePermissions.fromString("rw-------"))

        // The image of the project, as an image with `repository_in_image` is made: the repository at the first commit,
        // its origin the HTTPS URL without any credential.
        val seedService = service(credentialEnv)
        val seed = seedService.createAndStartContainer(
            DockerRuntimeConfig(DockerImage.fromDockerfile(tag = CLIENT_IMAGE, dockerfilePath = resource("client")))
        )
        val credential = GitCredentialConfig("$server:8443", USER_ENV, TOKEN_ENV)
        val clone = seed.runWithoutRecord("${git(credential)} clone -q $httpsUrl .", env = credentialEnv.map { (k, v) -> "$k=$v" })
        check(clone.output.isBlank() || "fatal" !in clone.output) { "Seeding the project image failed: ${clone.output}" }
        seed.commitToImage(repositoryImage)
        seedService.removeOwnContainers()

        newCommit = docker("exec", serverName, "commit.sh", "/srv/repo-content/v2/README.md", "Second version")
        Files.createDirectories(workDirectory.resolve("image"))
        workDirectory.resolve("image/Dockerfile").writeText("FROM $repositoryImage:latest\nWORKDIR /project\n")
        // An image without the repository, which the task clones.
        Files.createDirectories(workDirectory.resolve("clone-image"))
        workDirectory.resolve("clone-image/Dockerfile").writeText("FROM $CLIENT_IMAGE:latest\nWORKDIR /project\n")
    }

    @AfterAll
    fun cleanUp(): Unit = runBlocking {
        services.forEach { it.removeOwnContainers() }
        TerminalCommandRunner.runCommand("docker", "rm", "-f", serverName)
        (builtImages + projectImage + cloneImage + "$repositoryImage:latest").forEach { DockerContainerService.removeImage(it) }
        workDirectory.toFile().deleteRecursively()
    }

    @Test
    fun `HTTPS without a credential fails as F3 did, after three tries, without running the agent`(): Unit = inRealTime {
        val (config, validation) = preset("https")

        val run = validate(config.copy(gitCredentials = emptyList()), validation, newCommit)

        val reason = assertIs<RejectionReason.CommitNotFetchable>(assertIs<ExecutionValidationResult.Rejected>(run.result).reason)
        assertContains(reason.comments, newCommit)
        assertContains(reason.comments, httpsUrl)
        assertContains(reason.comments, "HTTPS without a git credential")
        assertContains(reason.comments, "could not read Username")
        assertContains(reason.comments, "try 3 of 3")
        assertFalse(run.agentRan)
    }

    @Test
    fun `HTTPS with the preset's credential fetches the new commit and leaves no token behind`(): Unit = inRealTime {
        val (config, validation) = preset("https")

        val run = validate(config, validation, newCommit) { container ->
            assertEquals(newCommit, container.run("git rev-parse HEAD").output.trim())
            assertContains(container.run("cat README.md").output, "Second version")
            val leaks = container.run("grep -rls $TOKEN /project/.git /root /etc/gitconfig 2>/dev/null; git config --show-origin --get-regexp credential; true")
            assertEquals("", leaks.output.trim(), "The token or a credential helper was written down")
            // Not recorded, so the token in the probe's command line doesn't end up in the actions.
            val environment = container.runWithoutRecord("printenv").output
            assertFalse(TOKEN in environment || TOKEN_ENV in environment, "Commands other than git's login see the credential")
        }

        val checkout = assertIs<ExecutionValidationResult.Accepted>(run.result).report.actions.filterIsInstance<ContainerAction.Checkout>().single()
        assertEquals(ContainerAction.Checkout(newCommit, httpsUrl, config.gitCredentials.single()), checkout)
    }

    @Test
    fun `a fresh HTTPS clone logs in with the preset's credential and leaves no token behind`(): Unit = inRealTime {
        val (preset, validation) = preset("https")
        val config = preset.copy(
            image = preset.image.copy(dockerfileDirectory = workDirectory.resolve("clone-image").toString(), dockerImageTag = cloneImage),
            repositoryInImage = false,
        )

        val run = validate(config, validation, newCommit) { container ->
            assertEquals(newCommit, container.run("git rev-parse HEAD").output.trim())
            assertContains(container.run("cat README.md").output, "Second version")
            val leaks = container.runWithoutRecord("grep -rls $TOKEN /project/.git /root /etc/gitconfig 2>/dev/null; git config --show-origin --get-regexp credential; true")
            assertEquals("", leaks.output.trim(), "The token or a credential helper was written down")
        }

        val clone = assertIs<ExecutionValidationResult.Accepted>(run.result).report.actions.filterIsInstance<ContainerAction.Clone>().single()
        assertEquals(ContainerAction.Clone(httpsUrl, newCommit, preset.gitCredentials.single()), clone)
    }

    @Test
    fun `a commit already in the image needs neither a fetch nor a credential`(): Unit = inRealTime {
        val (config, validation) = preset("https")

        val run = validate(config.copy(gitCredentials = emptyList()), validation, firstCommit, environment = emptyMap()) { container ->
            assertEquals(firstCommit, container.run("git rev-parse HEAD").output.trim())
        }

        assertIs<ExecutionValidationResult.Accepted>(run.result)
    }

    @Test
    fun `a credential variable missing on the host rejects the task before a container starts`(): Unit = inRealTime {
        val (config, validation) = preset("https")

        val run = validate(config, validation, newCommit, environment = mapOf(USER_ENV to "benchroom"))

        val reason = assertIs<RejectionReason.GitCredentialMissing>(assertIs<ExecutionValidationResult.Rejected>(run.result).reason)
        assertContains(reason.comments, TOKEN_ENV)
        assertFalse(run.agentRan)
        assertEquals("", docker("ps", "-aq", "--filter", "name=git-transport-test-$runId"), "A container was started")
    }

    @Test
    fun `SSH fetches the new commit with the key, without a credential helper`(): Unit = inRealTime {
        val (config, validation) = preset("ssh")
        assertEquals(CloneMethod.SSH, validation.cloneMethod)

        val run = validate(config, validation, newCommit) { container ->
            assertEquals(newCommit, container.run("git rev-parse HEAD").output.trim())
            assertContains(container.run("cat README.md").output, "Second version")
        }

        val checkout = assertIs<ExecutionValidationResult.Accepted>(run.result).report.actions.filterIsInstance<ContainerAction.Checkout>().single()
        assertEquals(sshUrl, checkout.repositoryUrl)
        assertNull(checkout.gitCredential)
    }

    @Test
    fun `SSH without a key fails with ssh's error`(): Unit = inRealTime {
        val (config, validation) = preset("ssh")

        val run = validate(config.copy(mounts = emptyList()), validation, newCommit)

        val reason = assertIs<RejectionReason.CommitNotFetchable>(assertIs<ExecutionValidationResult.Rejected>(run.result).reason)
        assertContains(reason.comments, "Permission denied (publickey)")
        assertContains(reason.comments, "SSH")
        assertFalse(run.agentRan)
    }

    @Test
    fun `the generated Dockerfile fetches with the credential as a build secret, which the image does not keep`(): Unit = inRealTime {
        val (config, validation) = preset("https")
        val actions = assertIs<ExecutionValidationResult.Accepted>(validate(config, validation, newCommit).result).report.actions
        val dockerfile = DockerfileContentGenerator().generate(DockerImage.fromTag("$repositoryImage:latest"), actions, initScript = "true").dockerFileContent
        val service = service(credentialEnv)

        val withoutSecrets = service.buildImage(dockerfile, builtImage("without-secrets"))
        assertNotEquals(0, withoutSecrets.exitCode)
        assertContains(withoutSecrets.output, "git fetch failed (try 3 of 3)")

        val build = service.buildImage(dockerfile, builtImage("with-secrets"), actions.gitCredentialEnv())
        assertEquals(0, build.exitCode, build.output)
        assertFalse(TOKEN in build.output, "The build log shows the token")
        val image = builtImages.last()
        assertEquals(newCommit, docker("run", "--rm", "--entrypoint", "git", image, "-C", "/project", "rev-parse", "HEAD"))
        assertFalse(TOKEN in docker("history", "--no-trunc", image), "A layer's command holds the token")
        val leaks = docker("run", "--rm", "--entrypoint", "sh", image, "-c", "grep -rls $TOKEN /project/.git /root /etc 2>/dev/null; true")
        assertEquals("", leaks, "The image holds the token")
    }

    @Test
    fun `the generated Dockerfile of a commit already in the image builds without the secrets`(): Unit = inRealTime {
        val (config, validation) = preset("https")
        val actions = assertIs<ExecutionValidationResult.Accepted>(validate(config, validation, firstCommit).result).report.actions
        assertEquals(config.gitCredentials.single(), actions.filterIsInstance<ContainerAction.Checkout>().single().gitCredential)
        val dockerfile = DockerfileContentGenerator().generate(DockerImage.fromTag("$repositoryImage:latest"), actions, initScript = "true").dockerFileContent

        val build = service(emptyMap()).buildImage(dockerfile, builtImage("present-without-secrets"))

        assertEquals(0, build.exitCode, build.output)
        assertEquals(firstCommit, docker("run", "--rm", "--entrypoint", "git", builtImages.last(), "-C", "/project", "rev-parse", "HEAD"))
    }

    // Real time: under runTest the validator's timeout would pass in virtual time while Docker works.
    private fun inRealTime(block: suspend () -> Unit) = runBlocking { withTimeout(DOCKER_TEST_TIMEOUT) { block() } }

    private class Run(val result: ExecutionValidationResult, val agentRan: Boolean)

    /** Validates a task at [commit] of the test repository; [inspect] looks at the container in place of the agent. */
    private suspend fun validate(
        config: DockerConfig,
        validation: ExecutionValidationConfig,
        commit: String,
        environment: Map<String, String> = credentialEnv,
        inspect: suspend (DockerContainer) -> Unit = {},
    ): Run {
        var agentRan = false
        val agent = object : ExecutionValidationAgent {
            override suspend fun execute(
                container: DockerContainer,
                taskBuilder: org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder,
                setupCommands: Map<String, List<String>>?,
            ): ExecutionValidationAgentResult {
                agentRan = true
                inspect(container)
                return ExecutionValidationAgentResult.Accepted(failToPass = emptyList(), passToPass = emptyList(), setupCommands = emptyMap())
            }
        }
        val task = dummyTaskBuilder(repository = dummyRepositoryBuilder(commit = commit, httpUrl = httpsUrl, sshUrl = sshUrl))
        val result = ExecutionValidator(
            dockerConfig = config,
            containerService = service(environment),
            executionValidationAgent = agent,
            executionValidationConfig = validation,
            memory = InMemoryValidationMemory(),
        ).validate(task)
        return Run(result, agentRan)
    }

    /** The preset of `git-transport/presets/<name>`, with this run's server, images and key filled in. */
    private fun preset(name: String): Pair<DockerConfig, ExecutionValidationConfig> {
        val docker = resource("presets/$name/docker.json").toFile().readText()
            .replace("{{IMAGE_DIRECTORY}}", workDirectory.resolve("image").toString())
            .replace("{{IMAGE_TAG}}", projectImage)
            .replace("{{GIT_SERVER}}", server)
            .replace("{{SSH_KEY}}", sshKey.toString())
        val validation = resource("presets/$name/executionvalidation.json").toFile().readText()
        return json.decodeFromString<DockerConfig>(docker) to json.decodeFromString<ExecutionValidationConfig>(validation)
    }

    private fun service(environment: Map<String, String>) = DockerContainerService(
        containerServiceId = "git-transport-test-$runId-${services.size}",
        sshAgent = UnavailableSSHAgent(),
        hostEnvironment = environment::get,
    ).also { services += it }

    private fun builtImage(name: String) = "git-transport-task-$runId-$name:latest".also { builtImages += it }

    private suspend fun awaitServer() {
        repeat(50) {
            if (TerminalCommandRunner.runCommand("docker", "exec", serverName, "sh", "-c", "pidof sshd && pidof lighttpd").exitCode == 0) return
            delay(200.milliseconds)
        }
        error("The git server did not start: ${TerminalCommandRunner.runCommand("docker", "logs", serverName, redirectErrorStream = true).output}")
    }

    private suspend fun docker(vararg args: String): String {
        val result = TerminalCommandRunner.runCommand("docker", *args, redirectErrorStream = true)
        check(result.exitCode == 0) { "docker ${args.joinToString(" ")} failed: ${result.output}" }
        return result.output.trim()
    }

    private fun resource(path: String): Path = Paths.get(javaClass.getResource("/git-transport/$path")!!.toURI())

    private companion object {
        const val SERVER_IMAGE = "git-transport-server-test"
        const val CLIENT_IMAGE = "git-transport-client-test"
        const val USER_ENV = "BENCHROOM_TEST_GIT_USER"
        const val TOKEN_ENV = "BENCHROOM_TEST_GIT_TOKEN"

        /** The server's login (`server/Dockerfile`); a fake, only valid for the test server. */
        const val TOKEN = "test-token-not-a-secret"
    }
}
