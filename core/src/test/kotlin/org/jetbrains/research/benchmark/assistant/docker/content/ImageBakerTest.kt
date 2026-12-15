package org.jetbrains.research.benchmark.assistant.docker.content

import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jetbrains.research.benchmark.assistant.DOCKER_TEST_TIMEOUT
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.docker.DockerRuntimeConfigs
import org.jetbrains.research.benchmark.assistant.docker.DockerContainerService
import org.jetbrains.research.benchmark.assistant.docker.DockerImage
import org.jetbrains.research.benchmark.assistant.docker.imagesave.ImageSaver
import org.jetbrains.research.benchmark.assistant.docker.imagesave.LocalImageSaver
import org.jetbrains.research.benchmark.assistant.execution.BaseImage
import org.jetbrains.research.benchmark.assistant.execution.ExecutionValidationRuntimeReport
import org.jetbrains.research.benchmark.assistant.docker.imagesave.NoOpImageSaver
import org.jetbrains.research.benchmark.assistant.docker.imagesave.RemoteImageSaver
import org.jetbrains.research.benchmark.assistant.docker.registry.DockerRegistryManager
import org.jetbrains.research.benchmark.assistant.execution.DockerfileValidatedTask
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.testutils.CalculatorFixtures.BASE_COMMIT
import org.jetbrains.research.benchmark.assistant.testutils.TestDataFactory.dummyTaskBuilder
import org.jetbrains.research.benchmark.assistant.util.TerminalCommandRunner.runCommand
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@Tag("docker")
class ImageBakerTest {

    private val containerServiceId = "image-baker-test-${UUID.randomUUID()}"
    private val containerService = DockerContainerService(containerServiceId = containerServiceId)
    private val generator = DockerfileContentGenerator(
        healthCheckPath = HEALTH_CHECK_PATH,
        projectSetupInitiationPath = "/usr/local/bin/project-setup-init.sh",
    )
    private val createdImages = mutableListOf<String>()

    @AfterEach
    fun cleanUp() = runTest {
        containerService.removeOwnContainers()
        createdImages.forEach { DockerContainerService.removeImage(it) }
    }

    @Test
    fun `bakes the validated Dockerfile into a saved image and removes container C`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(changeId = "calculator", dockerfile = calculatorDockerfile())
        val instanceId = validated.task.instanceId.lowercase()
        createdImages += listOf("$instanceId:$IMAGE_TAG", "image_bake-$instanceId:latest")

        val containersBefore = containers()

        val result = baker(LocalImageSaver(tag = IMAGE_TAG)).bake(validated, containerService)

        assertEquals(BakeResult.Baked("$instanceId:$IMAGE_TAG"), result)
        assertEquals(0, runInImage("$instanceId:$IMAGE_TAG", "test ! -e $HEALTH_CHECK_PATH").exitCode, "The init script's marker was not removed")
        assertEquals(emptySet(), containers() - containersBefore, "Container C was left behind")
        assertFalse(DockerContainerService.imageExists("image_bake-$instanceId:latest"), "The built image was left behind")
    }

    @Test
    fun `leaves a Maven project offline and without the warm-up's test reports`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(changeId = "maven-steps", dockerfile = calculatorDockerfile(), passToPass = listOf("mvn test -Dtest=SumTest"))
        val image = "${validated.task.instanceId.lowercase()}:$IMAGE_TAG"
        createdImages += listOf(image, "image_bake-${validated.task.instanceId.lowercase()}:latest")

        assertEquals(BakeResult.Baked(image), baker(LocalImageSaver(tag = IMAGE_TAG)).bake(validated, containerService))

        val settings = runInImage(image, "cat /root/.m2/settings.xml").output
        assertTrue("<offline>true</offline>" in settings && "<server>" !in settings, settings)
        assertEquals("", runInImage(image, "find /root/agent-work -path '*/target/surefire-reports' -o -name 'TEST-*.xml'").output.trim())
        assertEquals(0, runInImage(image, "test -d /root/agent-work/target/test-classes").exitCode, "The compiled tests must stay")
        assertEquals(
            "",
            runInImage(image, "ls \"${'$'}{GRADLE_USER_HOME:-${'$'}HOME/.gradle}/init.d\" 2>/dev/null").output.trim(),
            "No Gradle step belongs in a Maven project",
        )
    }


    @Test
    fun `leaves a Gradle project offline, with its caches kept, and without stale classpath indexes`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(changeId = "gradle-steps", dockerfile = GRADLE_PROJECT_WITH_WARM_UP_LEFTOVERS)
        val image = "${validated.task.instanceId.lowercase()}:$IMAGE_TAG"
        createdImages += listOf(image, "image_bake-${validated.task.instanceId.lowercase()}:latest")

        assertEquals(BakeResult.Baked(image), baker(LocalImageSaver(tag = IMAGE_TAG)).bake(validated, containerService))

        assertEquals(
            listOf("offline.gradle", "zz-cache-freeze.gradle", "zz-ij-classpath-index.gradle"),
            runInImage(image, "ls /root/.gradle/init.d").output.trim().lines(),
        )
        assertEquals("", runInImage(image, "find /root/agent-work -name classpath.index -o -path '*/build/reports' -o -path '*/build/test-results'").output.trim())
        assertEquals(0, runInImage(image, "test -f /root/agent-work/build/classes/Main.class").exitCode, "Compiled classes must stay")
        assertEquals(1, runInImage(image, "test -e /root/.m2/settings.xml").exitCode, "No Maven step belongs in a Gradle project")
    }

    @Test
    fun `the saved Gradle image builds offline, with its cache cleanup disabled and no classpath index`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(changeId = "gradle-durability", dockerfile = GRADLE_PROJECT, passToPass = listOf("gradle printTestProperties"))
        val image = "${validated.task.instanceId.lowercase()}:$IMAGE_TAG"
        createdImages += listOf(image, "image_bake-${validated.task.instanceId.lowercase()}:latest")

        assertEquals(BakeResult.Baked(image), baker(LocalImageSaver(tag = IMAGE_TAG)).bake(validated, containerService))

        // Gradle loads every init script for these runs, so a broken one fails them.
        val gradleRun = runInImage(image, "cd /root/agent-work && gradle -q printTestProperties 2>&1")
        assertEquals(0, gradleRun.exitCode, gradleRun.output)
        assertTrue("idea.classpath.index.enabled=false" in gradleRun.output, "Test JVM properties: ${gradleRun.output}")
        assertTrue("cache-cleanup-disabled=true" in gradleRun.output, "Gradle's cache cleanup is still on: ${gradleRun.output}")
        // Online, Gradle would look the missing dependency up and report "Could not find" instead.
        val resolution = runInImage(image, "cd /root/agent-work && gradle -q resolveCompileClasspath 2>&1")
        assertTrue("available for offline mode" in resolution.output, "Expected Gradle to stay offline: ${resolution.output}")
        assertEquals(1, runInImage(image, "test -e /root/gradle-user-home/gradle.properties").exitCode, "Credentials in the moved Gradle home were kept")
    }

    @Test
    fun `scrubs the credentials on a Maven image where the scrub's pkill can find processes`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        // `pkill -f mvn` matched the shell running the scrub when the script was on its command line.
        val validated = validatedTask(changeId = "pkill", dockerfile = MAVEN_PROJECT_WITH_PKILL)
        val image = "${validated.task.instanceId.lowercase()}:$IMAGE_TAG"
        createdImages += listOf(image, "image_bake-${validated.task.instanceId.lowercase()}:latest")

        assertEquals(BakeResult.Baked(image), baker(LocalImageSaver(tag = IMAGE_TAG)).bake(validated, containerService))

        assertEquals(1, runInImage(image, "test -e /root/.netrc").exitCode, "The scrub left the init script's credentials")
        assertFalse("<server>" in runInImage(image, "cat /root/.m2/settings.xml").output, "The scrub left Maven's credentials")
    }

    @Test
    fun `removes the credentials of a build tool the project does not use`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(changeId = "unselected-credentials", dockerfile = GRADLE_PROJECT_WITH_MAVEN_CREDENTIALS)
        val image = "${validated.task.instanceId.lowercase()}:$IMAGE_TAG"
        createdImages += listOf(image, "image_bake-${validated.task.instanceId.lowercase()}:latest")

        assertEquals(BakeResult.Baked(image), baker(LocalImageSaver(tag = IMAGE_TAG)).bake(validated, containerService))

        assertEquals(1, runInImage(image, "test -e /root/.m2/settings.xml").exitCode, "A Gradle project kept Maven's credentials")
    }

    @Test
    fun `detects the build system before the warm-up, whose build files do not count`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        // A pom.xml found after the warm-up would make this Gradle project a Maven one with an empty repository.
        val validated = validatedTask(changeId = "markers-after-warm-up", dockerfile = projectImage(), passToPass = listOf("touch pom.xml"))
        val image = "${validated.task.instanceId.lowercase()}:$IMAGE_TAG"
        createdImages += listOf(image, "image_bake-${validated.task.instanceId.lowercase()}:latest")

        assertEquals(BakeResult.Baked(image), baker(LocalImageSaver(tag = IMAGE_TAG)).bake(validated, containerService))
    }

    @Test
    fun `fails the bake of a Maven project whose local repository stayed empty`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(changeId = "cold-maven", dockerfile = projectImage(buildFile = "pom.xml"))
        createdImages += listOf("${validated.task.instanceId.lowercase()}:$IMAGE_TAG", "image_bake-${validated.task.instanceId.lowercase()}:latest")

        val result = baker(LocalImageSaver(tag = IMAGE_TAG)).bake(validated, containerService)

        assertEquals(BakeResult.Failed("~/.m2/repository is empty: the image is not warm at all"), result)
    }

    @Test
    fun `the saved image starts with its init script, like an image that was never baked`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(changeId = "normal-start", dockerfile = calculatorDockerfile())
        val instanceId = validated.task.instanceId.lowercase()
        val image = "$instanceId:$IMAGE_TAG"
        createdImages += listOf(image, "image_bake-$instanceId:latest")
        baker(LocalImageSaver(tag = IMAGE_TAG)).bake(validated, containerService)

        val config = runCommand("docker", "image", "inspect", "--format", "{{json .Config.Entrypoint}} {{json .Config.Cmd}}", image)
        assertEquals("""["/usr/local/bin/project-setup-init.sh"] ["tail","-f","/dev/null"]""", config.output.trim())
        val container = runCommand("docker", "run", "-d", image).output.trim()
        try {
            // The bake removed the marker, so only the init script running again can bring it back.
            val ready = (1..60).any { (runCommand("docker", "exec", container, "test", "-f", HEALTH_CHECK_PATH).exitCode == 0).also { if (!it) Thread.sleep(1000) } }
            assertTrue(ready, "The init script did not run on a normal start: ${runCommand("docker", "logs", container).output}")
        } finally {
            runCommand("docker", "rm", "-f", container)
        }
    }

    @Test
    fun `mounts the host's SSH agent into container C for the init script`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val dockerDesktop = "Docker Desktop" in runCommand("docker", "info", "--format", "{{.OperatingSystem}}").output
        val hostSocket = System.getenv("SSH_AUTH_SOCK")?.takeIf { Files.exists(Path.of(it)) }
        assumeTrue(dockerDesktop || hostSocket != null, "No SSH agent to forward on this host")
        val validated = validatedTask(changeId = "ssh-agent", dockerfile = ENTRYPOINT_CHECKING_SSH_AGENT)
        val instanceId = validated.task.instanceId.lowercase()
        createdImages += listOf("$instanceId:$IMAGE_TAG", "image_bake-$instanceId:latest")

        baker(LocalImageSaver(tag = IMAGE_TAG)).bake(validated, containerService)

        assertEquals("socket", runInImage("$instanceId:$IMAGE_TAG", "cat /root/ssh-agent-seen").output.trim())
    }

    @Test
    fun `warms the caches with the task's own test commands before saving the image`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        // At the base commit ProductTest does not exist yet, so its filter matches nothing; SumTest runs. Each
        // stage's commands also leave a marker, and F2P's second one repeats its first with surrounding spaces.
        val validated = validatedTask(
            changeId = "warm-up",
            dockerfile = calculatorDockerfile(),
            failToPass = listOf("mvn test -Dtest=ProductTest", "echo f2p >> /root/warm-up-runs", "  echo f2p >> /root/warm-up-runs  "),
            passToPass = listOf("mvn test -Dtest=SumTest", "echo p2p >> /root/warm-up-runs"),
        )
        val instanceId = validated.task.instanceId.lowercase()
        createdImages += listOf("$instanceId:$IMAGE_TAG", "image_bake-$instanceId:latest")

        val result = baker(LocalImageSaver(tag = IMAGE_TAG)).bake(validated, containerService)

        assertEquals(BakeResult.Baked("$instanceId:$IMAGE_TAG"), result)
        // The init script only compiles the main sources; the test classes come from the warm-up.
        val testClasses = runInImage("$instanceId:$IMAGE_TAG", "test -f /root/agent-work/target/test-classes/SumTest.class")
        assertEquals(0, testClasses.exitCode, "Expected the warm-up's compiled tests in the saved image")
        assertEquals(
            listOf("f2p", "p2p"),
            runInImage("$instanceId:$IMAGE_TAG", "cat /root/warm-up-runs").output.trim().lines(),
            "Expected F2P before P2P, and the repeated command run once",
        )
    }

    @Test
    fun `fails the bake and saves nothing when a warm-up command never gets to build`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(
            changeId = "warm-up-fatal",
            dockerfile = calculatorDockerfile(),
            passToPass = listOf("mvn test -Dtest=SumTest -pl missing-module"),
        )
        val instanceId = validated.task.instanceId.lowercase()
        createdImages += listOf("$instanceId:$IMAGE_TAG", "image_bake-$instanceId:latest")

        val containersBefore = containers()

        val result = baker(LocalImageSaver(tag = IMAGE_TAG)).bake(validated, containerService)

        assertIs<BakeResult.Failed>(result)
        assertTrue("BUILD_FAILED mvn test -Dtest=SumTest -pl missing-module" in result.reason, result.reason)
        assertFalse(DockerContainerService.imageExists("$instanceId:$IMAGE_TAG"), "Nothing may be saved after a fatal warm-up")
        assertEquals(emptySet(), containers() - containersBefore, "Container C was left behind")
        assertFalse(DockerContainerService.imageExists("image_bake-$instanceId:latest"), "The built image was left behind")
    }

    @Test
    fun `fails the bake when a warm-up command does not finish in time`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(changeId = "warm-up-timeout", dockerfile = calculatorDockerfile(), passToPass = listOf("sleep 60"))
        val instanceId = validated.task.instanceId.lowercase()
        createdImages += listOf("$instanceId:$IMAGE_TAG", "image_bake-$instanceId:latest")

        val result = baker(LocalImageSaver(tag = IMAGE_TAG), warmUpTimeout = 2.seconds).bake(validated, containerService)

        assertIs<BakeResult.Failed>(result)
        assertTrue("TIMEOUT sleep 60" in result.reason, result.reason)
    }

    @Test
    fun `refuses to commit a container where a credential survived the scrub`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        // A file the scrub does not know, in the project.
        val dockerfile = projectImage(initScript = "mkdir -p /root/agent-work/config && echo \"token=${'$'}DOCKER_HUB_TOKEN\" > /root/agent-work/config/app.properties")

        val reason = bakeRejected(dockerfile, changeId = "leaked-token", credentials = credentials(dockerHubToken = "bake-test-token"))

        assertTrue("still readable in container C" in reason, reason)
    }

    @Test
    fun `refuses to commit a container with Docker registry credentials, which are base64-encoded`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        // Where a project's own Docker config lives; the scrub only removes the home's.
        val auth = Base64.getEncoder().encodeToString("bake-test-hub-user:bake-test-hub-token".toByteArray())
        val dockerfile = projectImage(
            // On two lines, which a line-based search misses.
            initScript = "mkdir -p /root/agent-work/.docker && printf '{\"auths\": {\"registry.example\": {\"auth\":\\n\"$auth\"}}}\\n' > /root/agent-work/.docker/config.json",
        )

        val reason = bakeRejected(dockerfile, changeId = "docker-auth", credentials = credentials(dockerHubUsername = "bake-test-hub-user", dockerHubToken = "bake-test-hub-token"))

        assertEquals("Docker registry credentials are still in /root/agent-work/.docker/config.json in container C, so it is not committed", reason)
    }

    @Test
    fun `rejects a committed image that carries a credential in its environment`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val dockerfile = projectImage().replace("WORKDIR /root/agent-work", "ENV DOCKER_HUB_TOKEN=set-by-the-dockerfile\nWORKDIR /root/agent-work")

        val reason = bakeRejected(dockerfile, changeId = "env-credential")

        assertTrue("carries credentials in its environment: [DOCKER_HUB_TOKEN]" in reason, reason)
    }

    @Test
    fun `rejects the image before pushing it, when the remote saver publishes`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(
            changeId = "env-credential-remote",
            dockerfile = projectImage().replace("WORKDIR /root/agent-work", "ENV DOCKER_HUB_TOKEN=set-by-the-dockerfile\nWORKDIR /root/agent-work"),
        )
        val instanceId = validated.task.instanceId.lowercase()
        val remoteTag = "localhost:1/bake-test/$instanceId:$IMAGE_TAG"
        createdImages += listOf("$instanceId:$IMAGE_TAG", "image_bake-$instanceId:latest", remoteTag)
        // Nothing listens on port 1: a push would fail with "Push failed" instead of the rejection.
        val unreachableRegistry = DockerRegistryManager(
            username = "user",
            password = "password",
            registryAddress = "localhost:1",
            repositoryAddress = "localhost:1/bake-test",
            uploadTimeout = 1.minutes,
        )

        val result = baker(RemoteImageSaver(unreachableRegistry, tag = IMAGE_TAG)).bake(validated, containerService)

        assertIs<BakeResult.Failed>(result)
        assertTrue("carries credentials in its environment: [DOCKER_HUB_TOKEN]" in result.reason, result.reason)
        assertFalse(DockerContainerService.imageExists("$instanceId:$IMAGE_TAG"), "The rejected image was kept")
        assertFalse(DockerContainerService.imageExists(remoteTag), "The rejected image was tagged for the push")
    }

    @Test
    fun `a credentials provider that fails leaves no container and no image behind`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(changeId = "failing-credentials", dockerfile = projectImage())
        val instanceId = validated.task.instanceId.lowercase()
        createdImages += listOf("$instanceId:$IMAGE_TAG", "image_bake-$instanceId:latest")
        val baker = ImageBakerImpl(
            LocalImageSaver(tag = IMAGE_TAG),
            healthCheckPath = HEALTH_CHECK_PATH,
            credentials = { error("credentials unavailable") },
        )
        val containersBefore = containers()

        val failure = assertFails { baker.bake(validated, containerService) }

        assertEquals("credentials unavailable", failure.message)
        assertEquals(emptySet(), containers() - containersBefore, "Container C was left behind")
        assertFalse(DockerContainerService.imageExists("image_bake-$instanceId:latest"), "The built image was left behind")
    }

    @Test
    fun `a credential added to the catalog reaches the init script`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(
            changeId = "synthetic-reaches-init",
            dockerfile = projectImage(initScript = "echo \"${'$'}{#${SYNTHETIC.name}}\" > /root/agent-work/synthetic-length"),
        )
        val instanceId = validated.task.instanceId.lowercase()
        createdImages += listOf("$instanceId:$IMAGE_TAG", "image_bake-$instanceId:latest")

        assertEquals(BakeResult.Baked("$instanceId:$IMAGE_TAG"), syntheticBaker().bake(validated, containerService))

        // Its length only: the value itself would be a leak.
        assertEquals("${SYNTHETIC_VALUE.length}", runInImage("$instanceId:$IMAGE_TAG", "cat /root/agent-work/synthetic-length").output.trim())
    }

    @Test
    fun `a credential added to the catalog is found in a file`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(
            changeId = "synthetic-in-file",
            dockerfile = projectImage(initScript = "mkdir -p /root/agent-work/config && echo \"token=${SYNTHETIC.shell}\" > /root/agent-work/config/app.properties"),
        )
        val instanceId = validated.task.instanceId.lowercase()
        createdImages += listOf("$instanceId:$IMAGE_TAG", "image_bake-$instanceId:latest")

        val result = syntheticBaker().bake(validated, containerService)

        assertIs<BakeResult.Failed>(result)
        assertTrue("still readable in container C" in result.reason, result.reason)
    }

    @Test
    fun `a credential added to the catalog is rejected in the image environment, under its name and its alias`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val env = "ENV ${SYNTHETIC.name}=set-by-the-dockerfile ${SYNTHETIC_ALIAS}=set-by-the-dockerfile"
        val validated = validatedTask(changeId = "synthetic-in-env", dockerfile = projectImage().replace("WORKDIR /root/agent-work", "$env\nWORKDIR /root/agent-work"))
        val instanceId = validated.task.instanceId.lowercase()
        createdImages += listOf("$instanceId:$IMAGE_TAG", "image_bake-$instanceId:latest")

        // This bake has no value for it: the check covers every registered name all the same.
        val result = ImageBakerImpl(
            LocalImageSaver(tag = IMAGE_TAG),
            healthCheckPath = HEALTH_CHECK_PATH,
            credentialCatalog = SYNTHETIC_CATALOG,
            credentials = { SYNTHETIC_CATALOG.withValues(emptyMap()) },
        ).bake(validated, containerService)

        assertIs<BakeResult.Failed>(result)
        assertTrue("carries credentials in its environment" in result.reason, result.reason)
        assertTrue(SYNTHETIC.name in result.reason && SYNTHETIC_ALIAS in result.reason, result.reason)
        assertFalse(DockerContainerService.imageExists("$instanceId:$IMAGE_TAG"), "The rejected image was kept")
    }

    @Test
    fun `makes package installs non-fatal without changing registry logins`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(changeId = "entrypoint-patches", dockerfile = ENTRYPOINT_WITH_LOGIN_AND_INSTALLS)
        val instanceId = validated.task.instanceId.lowercase()
        createdImages += listOf("$instanceId:$IMAGE_TAG", "image_bake-$instanceId:latest")

        val result = baker(LocalImageSaver(tag = IMAGE_TAG)).bake(validated, containerService)

        assertEquals(BakeResult.Baked("$instanceId:$IMAGE_TAG"), result)
        val script = runInImage("$instanceId:$IMAGE_TAG", "cat /usr/local/bin/project-setup-init.sh").output.lines()
        assertTrue(script.any { it.trim() == "apt-get install -y curl || true" }, script.joinToString("\n"))
        assertTrue(script.any { it.trim() == "docker login ghcr.io -u user --password-stdin" }, "Registry login behavior should not be changed")
    }

    @Test
    fun `bakes an image whose user isn't root in its own working directory, as that user`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(changeId = "non-root", dockerfile = NON_ROOT_PROJECT, passToPass = listOf("touch warmed-up"))
        val image = "${validated.task.instanceId.lowercase()}:$IMAGE_TAG"
        createdImages += listOf(image, "image_bake-${validated.task.instanceId.lowercase()}:latest")
        assertEquals(BakeResult.Baked(image), baker(LocalImageSaver(tag = IMAGE_TAG)).bake(validated, containerService))

        assertEquals("builder", DockerContainerService.imageConfig(image).user, "The saved image lost its user")
        assertEquals(0, runInImage(image, "test -e /home/builder/project/warmed-up").exitCode, "The warm-up did not run in the image's working directory")
        // The init script is root's, so the patches only change it when they run as root.
        val script = runInImage(image, "cat /usr/local/bin/project-setup-init.sh").output.lines()
        assertTrue(script.any { it.trim() == "apt-get install -y curl || true" }, script.joinToString("\n"))
        assertTrue(script.any { it.trim() == "docker login ghcr.io -u user --password-stdin" }, "Registry login behavior should not be changed")
        for (directory in listOf("/logs/agent", "/logs/verifier", "/logs/artifacts", "/tests", "/solution")) {
            assertEquals(0, runInImage(image, "test -d $directory -a -w $directory -a -x $directory").exitCode, "Harbor cannot write into $directory as the image's user")
        }
    }


    @Test
    fun `fails the bake when the Dockerfile does not build`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(changeId = "broken-dockerfile", dockerfile = "FROM debian:bookworm-slim\nRUN false")
        createdImages += "image_bake-${validated.task.instanceId.lowercase()}:latest"

        val result = baker(LocalImageSaver(tag = IMAGE_TAG)).bake(validated, containerService)

        assertIs<BakeResult.Failed>(result)
        assertTrue("did not complete successfully" in result.reason, "Expected the build failure, got: ${result.reason}")
    }

    @Test
    fun `fails the bake and removes container C when the image cannot be pushed`() = runTest(timeout = DOCKER_TEST_TIMEOUT) {
        val validated = validatedTask(changeId = "unreachable-registry", dockerfile = calculatorDockerfile())
        val instanceId = validated.task.instanceId.lowercase()
        createdImages += listOf("$instanceId:$IMAGE_TAG", "image_bake-$instanceId:latest", "localhost:1/bake-test/$instanceId:$IMAGE_TAG")
        // Nothing listens on port 1, so the push fails as soon as the image is committed.
        val unreachableRegistry = DockerRegistryManager(
            username = "user",
            password = "password",
            registryAddress = "localhost:1",
            repositoryAddress = "localhost:1/bake-test",
            uploadTimeout = 1.minutes,
        )

        val containersBefore = containers()

        val failure = assertFails { baker(RemoteImageSaver(unreachableRegistry, tag = IMAGE_TAG)).bake(validated, containerService) }

        assertTrue("Push failed for localhost:1" in failure.message.orEmpty(), "Expected the push to fail, got: $failure")

        assertEquals(emptySet(), containers() - containersBefore, "Container C was left behind")
    }

    @Test
    fun `does not touch Docker when images are not saved`() = runTest {
        val result = baker(NoOpImageSaver).bake(validatedTask(changeId = "no-saving", dockerfile = "FROM scratch"), mockk())

        assertEquals(BakeResult.Baked(imageUrl = null), result)
    }

    private fun baker(
        imageSaver: ImageSaver,
        warmUpTimeout: Duration = 10.minutes,
        credentials: BakeCredentials = credentials(),
    ) = ImageBakerImpl(
        imageSaver,
        healthCheckPath = HEALTH_CHECK_PATH,
        credentials = { credentials },
        warmUpTimeout = warmUpTimeout,
    )

    private fun credentials(
        dockerHubUsername: String = "",
        dockerHubToken: String = "",
    ) = Credentials.catalog.withValues(
        mapOf(
            Credentials.DOCKER_HUB_USERNAME to dockerHubUsername,
            Credentials.DOCKER_HUB_TOKEN to dockerHubToken,
        )
    )

    private suspend fun runInImage(image: String, script: String) =
        runCommand("docker", "run", "--rm", "--entrypoint", "bash", image, "-c", script)

    /** The Dockerfile generated for the calculator after the agent ran `mvn compile`. */
    private suspend fun calculatorDockerfile(): String {
        val calculatorConfig = DockerRuntimeConfigs.calculatorConfig
        val container = containerService.startContainerWithNewProject(
            dockerConfig = calculatorConfig,
            repositoryUrl = "/root/calculator",
            commitHash = BASE_COMMIT,
        )
        container.run("mvn compile")
        val report = ExecutionValidationRuntimeReport(
            failToPass = emptyList(),
            passToPass = emptyList(),
            actions = container.actions,
            baseImage = BaseImage.of(DockerImage.fromTag(calculatorConfig.image.tag)),
            setupCommands = mapOf("" to listOf("mvn compile")),
        )
        return generator.generate(report).dockerFileContent
    }

    private fun validatedTask(
        changeId: String,
        dockerfile: String,
        failToPass: List<String> = emptyList(),
        passToPass: List<String> = emptyList(),
    ) = DockerfileValidatedTask(
        task = dummyTaskBuilder(
            repoName = "image-baker",
            changeId = changeId,
            tests = SWETask.Tests(
                failToPass = failToPass.map { TestSuite(it, executionCommand = it) },
                passToPass = passToPass.map { TestSuite(it, executionCommand = it) },
            ),
        ).apply { repository.environment = Environment(dockerFileContent = dockerfile) }.build(),
        isDockerInDocker = false,
    )

    /**
     * This test's containers, by the name its container service gives them, so other Docker activity on the host does
     * not count. Not by image: the bake removes the image its container ran.
     */
    private suspend fun containers(): Set<String> =
        runCommand("docker", "ps", "-aq", "--no-trunc", "--filter", "name=^$containerServiceId-container-")
            .output.lines().filter { it.isNotBlank() }.toSet()

    private suspend fun bakeRejected(dockerfile: String, changeId: String, credentials: BakeCredentials = credentials()): String {
        val validated = validatedTask(changeId = changeId, dockerfile = dockerfile)
        val instanceId = validated.task.instanceId.lowercase()
        createdImages += listOf("$instanceId:$IMAGE_TAG", "image_bake-$instanceId:latest")

        val result = baker(LocalImageSaver(tag = IMAGE_TAG), credentials = credentials).bake(validated, containerService)

        assertIs<BakeResult.Failed>(result)
        assertFalse(DockerContainerService.imageExists("$instanceId:$IMAGE_TAG"), "A rejected image was kept")
        return result.reason
    }

    /** A baker whose catalog knows only [SYNTHETIC], which no provider-specific code mentions. */
    private fun syntheticBaker() = ImageBakerImpl(
        LocalImageSaver(tag = IMAGE_TAG),
        healthCheckPath = HEALTH_CHECK_PATH,
        credentialCatalog = SYNTHETIC_CATALOG,
    )

    private companion object {
        const val HEALTH_CHECK_PATH = "/tmp/project-setup-complete"
        const val SYNTHETIC_ALIAS = "BAKE_TEST_REGISTRY_PASSWORD"
        const val SYNTHETIC_VALUE = "bake-test-synthetic-token"
        val SYNTHETIC = CredentialDefinition("BAKE_TEST_REGISTRY_TOKEN", aliases = setOf(SYNTHETIC_ALIAS))
        val SYNTHETIC_CATALOG = CredentialCatalog(listOf(CredentialSource(listOf(SYNTHETIC)) { mapOf(SYNTHETIC to SYNTHETIC_VALUE) }))
        const val IMAGE_TAG = "bake-test"

        /**
         * A project at the base images' working directory that the bake recognises by [buildFile], with an init
         * script that runs [initScript] and then signals that it is done. Nothing is built, so a Gradle project
         * needs no warm cache; a Maven project's empty local repository fails the bake.
         */
        fun projectImage(buildFile: String = "build.gradle", setup: String = "true", initScript: String = "true") = """
            FROM debian:bookworm-slim
            WORKDIR /root/agent-work
            RUN touch $buildFile && $setup
            RUN cat <<'SCRIPT' > /usr/local/bin/project-setup-init.sh
            #!/bin/bash
            $initScript
            touch $HEALTH_CHECK_PATH
            SCRIPT
            RUN chmod +x /usr/local/bin/project-setup-init.sh
            ENTRYPOINT ["/usr/local/bin/project-setup-init.sh"]
        """.trimIndent()

        val ENTRYPOINT_CHECKING_SSH_AGENT = projectImage(initScript = "[ -S \"${'$'}SSH_AUTH_SOCK\" ] && echo socket > /root/ssh-agent-seen")

        /** The lines to patch are in a function that never runs, so the init script needs no network. */
        val ENTRYPOINT_WITH_LOGIN_AND_INSTALLS = projectImage(
            initScript = """
                set -e
                never_called() {
                  apt-get install -y curl
                  docker login ghcr.io -u user --password-stdin
                }
            """.trimIndent().replace("\n", "\n            "),
        )

        /**
         * A project in a user's home, with that user set in the image. Its init script is root's, as the generated
         * Dockerfile writes it. The lines to patch are in a function that never runs, so the init script needs no network.
         */
        val NON_ROOT_PROJECT = listOf(
            "FROM debian:bookworm-slim",
            "RUN useradd -m builder",
            "WORKDIR /home/builder/project",
            "RUN touch build.gradle && chown -R builder /home/builder/project",
            "RUN cat <<'SCRIPT' > /usr/local/bin/project-setup-init.sh",
            "#!/bin/bash",
            "set -e",
            "never_called() {",
            "  apt-get install -y curl",
            "  docker login ghcr.io -u user --password-stdin",
            "}",
            "touch $HEALTH_CHECK_PATH",
            "SCRIPT",
            "RUN chmod 755 /usr/local/bin/project-setup-init.sh",
            "USER builder",
            "ENTRYPOINT [\"/usr/local/bin/project-setup-init.sh\"]",
        ).joinToString("\n")


        /**
         * A Gradle project in the official Gradle image. Its one dependency does not exist, so resolving it shows
         * whether Gradle went to the network or stayed offline; its task prints what the test JVM would get, and its
         * settings print whether Gradle's cache cleanup is disabled, which init scripts set before them. That
         * image keeps `~/.gradle` on a volume, which `docker commit` leaves out, so Gradle's home is moved off it.
         */
        val GRADLE_PROJECT = """
            FROM gradle:8.10.2-jdk17
            ENV GRADLE_USER_HOME=/root/gradle-user-home
            WORKDIR /root/agent-work
            RUN cat <<'SETTINGS' > settings.gradle
            rootProject.name = 'bake-test'
            println "cache-cleanup-disabled=" + (settings.caches.cleanup.get() == org.gradle.api.cache.Cleanup.DISABLED)
            SETTINGS
            RUN git init -q . && cat <<'BUILD' > build.gradle
            plugins { id 'java' }
            repositories { mavenCentral() }
            dependencies { implementation 'org.example.bake-test:does-not-exist:1.0' }
            tasks.register('printTestProperties') {
                doLast { tasks.test.systemProperties.each { key, value -> println "${'$'}key=${'$'}value" } }
            }
            tasks.register('resolveCompileClasspath') {
                doLast { configurations.compileClasspath.resolve() }
            }
            BUILD
            RUN cat <<'SCRIPT' > /usr/local/bin/project-setup-init.sh
            #!/bin/bash
            mkdir -p "${'$'}GRADLE_USER_HOME" && echo "BAKE_TEST_TOKEN=bake-test-token" > "${'$'}GRADLE_USER_HOME/gradle.properties"
            touch $HEALTH_CHECK_PATH
            SCRIPT
            RUN chmod +x /usr/local/bin/project-setup-init.sh
            ENTRYPOINT ["/usr/local/bin/project-setup-init.sh"]
        """.trimIndent()

        /** What a Gradle warm-up leaves behind: compiled classes, test reports and an IntelliJ classpath index. */
        /** A Maven project with one cached artefact, `procps` for `pkill`, and an init script that writes credentials. */
        val MAVEN_PROJECT_WITH_PKILL = projectImage(
            buildFile = "pom.xml",
            setup = "apt-get update && apt-get install -y procps && mkdir -p /root/.m2/repository/x && touch /root/.m2/repository/x/x.jar",
            initScript = "echo 'machine example.org password bake-test-secret' > /root/.netrc && " +
                "echo '<settings><servers><server><password>bake-test-secret</password></server></servers></settings>' > /root/.m2/settings.xml",
        )

        val GRADLE_PROJECT_WITH_MAVEN_CREDENTIALS = projectImage(
            initScript = "mkdir -p /root/.m2 && echo '<settings><servers><server><password>bake-test-secret</password></server></servers></settings>' > /root/.m2/settings.xml",
        )

        val GRADLE_PROJECT_WITH_WARM_UP_LEFTOVERS = projectImage(
            setup = "mkdir -p build/classes build/reports/tests build/test-results/test && touch build/classes/Main.class " +
                "build/classes/classpath.index build/reports/tests/index.html build/test-results/test/TEST-MainTest.xml",
        )
    }
}
