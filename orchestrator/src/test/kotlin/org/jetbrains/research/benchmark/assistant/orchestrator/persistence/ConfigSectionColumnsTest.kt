package org.jetbrains.research.benchmark.assistant.orchestrator.persistence

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.*
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.createPresetFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.Preset
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.ConfigRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.UserRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

/**
 * ConfigRepository writes and reads the main, docker, execution validation and task generation sections field by
 * field, so a field added to one of their classes without a column is silently reset to its default whenever a preset
 * goes through the orchestrator (the pipeline still reads it from a local preset directory). Each test stores a section
 * with every field set and compares what it reads back whole. A new field fails first until [everyFieldPreset] sets
 * it, then until it has a Flyway migration in `db/migration`, a column in `ConfigTables.kt` and its insert and read in
 * ConfigRepository.
 *
 * The search sections are left out: SearchFilterSerializer stores each filter as one JSON document, which keeps every
 * field.
 */
class ConfigSectionColumnsTest {

    companion object {
        /**
         * Only a local run reads these: an orchestrated run writes its tasks to the orchestrator and never pulls or
         * pushes artifacts. The orchestrator does not store them, so they read back as their defaults.
         */
        private val LOCAL_RUN_SETTINGS = setOf("dataset_type", "artifacts")

        private val withoutDefaults = Json { encodeDefaults = false }
        private val withDefaults = Json { encodeDefaults = true }

        @JvmStatic
        @BeforeAll
        fun setUpDatabase() {
            Database.connect(SingleConnectionDataSource())
        }
    }

    private lateinit var stored: Preset

    @BeforeEach
    fun storeEveryField() {
        resetDatabase()
        runBlocking {
            val owner = UserRepository(Dispatchers.IO).findOrCreate("tester@example.com")
            val configRepo = ConfigRepository(dispatcher = Dispatchers.IO)
            val preset = configRepo.createPresetFromRequest(everyFieldPreset, ownerId = owner.id, ownerEmail = owner.email)
            stored = assertNotNull(configRepo.findPresetById(preset.id, OwnerScope.All))
        }
    }

    @Test
    fun `every field of the main section is stored by the orchestrator, except the local-run settings`() {
        assertStored(MainConfig.serializer(), everyFieldPreset.main, stored.main, notStored = LOCAL_RUN_SETTINGS)
    }

    @Test
    fun `every field of the docker section is stored by the orchestrator`() {
        assertStored(DockerConfig.serializer(), everyFieldPreset.docker, stored.docker)
    }

    @Test
    fun `every field of the execution validation section is stored by the orchestrator`() {
        assertStored(
            ExecutionValidationConfig.serializer(),
            everyFieldPreset.executionValidation,
            stored.executionValidation,
            allowedDefaults = setOf("agentProfile"),
        )
    }

    @Test
    fun `every field of the task generation section is stored by the orchestrator`() {
        assertStored(TaskGenerationConfig.serializer(), everyFieldPreset.taskGeneration, stored.taskGeneration)
    }

    /** [notStored] must read back differently: a field that reads back as written is stored after all. */
    private fun <T> assertStored(
        serializer: KSerializer<T>,
        written: T,
        read: T,
        notStored: Set<String> = emptySet(),
        allowedDefaults: Set<String> = emptySet(),
    ) {
        val section = serializer.descriptor.serialName.substringAfterLast('.')
        assertEquals(
            allowedDefaults, fieldsLeftAtDefault(serializer, written),
            "$section: the fixture leaves these fields at their default, so the round trip cannot show that they are stored",
        )
        val writtenJson = withDefaults.encodeToJsonElement(serializer, written).jsonObject
        val readJson = withDefaults.encodeToJsonElement(serializer, read).jsonObject
        assertEquals(writtenJson.without(notStored), readJson.without(notStored), "$section: some fields are not stored")
        for (name in notStored) {
            assertNotEquals(writtenJson[name], readJson[name], "$section: $name reads back as written, drop it from the fields that are not stored")
        }
    }

    /**
     * The fields that [value] leaves at their default or null, nested ones as `image.build_platform` and those of list
     * elements as `mounts[].type`. Encoded without defaults, such a field is left out; a list element's field counts as
     * set when any element sets it.
     */
    private fun <T> fieldsLeftAtDefault(serializer: KSerializer<T>, value: T): Set<String> =
        fieldPaths(serializer.descriptor) - keyPaths(withoutDefaults.encodeToJsonElement(serializer, value))

    private fun fieldPaths(descriptor: SerialDescriptor, path: String = ""): Set<String> = when (descriptor.kind) {
        StructureKind.CLASS -> (0 until descriptor.elementsCount).flatMapTo(mutableSetOf()) { i ->
            val field = child(path, descriptor.getElementName(i))
            fieldPaths(descriptor.getElementDescriptor(i), field) + field
        }
        StructureKind.LIST -> fieldPaths(descriptor.getElementDescriptor(0), "$path[]")
        else -> emptySet()
    }

    private fun keyPaths(element: JsonElement, path: String = ""): Set<String> = when (element) {
        is JsonObject -> element.filterValues { it !is JsonNull }.flatMapTo(mutableSetOf()) { (name, value) ->
            val key = child(path, name)
            keyPaths(value, key) + key
        }
        is JsonArray -> element.flatMapTo(mutableSetOf()) { keyPaths(it, "$path[]") }
        else -> emptySet()
    }

    private fun child(path: String, name: String) = if (path.isEmpty()) name else "$path.$name"

    private fun JsonObject.without(names: Set<String>) = JsonObject(filterKeys { it !in names })
}

/**
 * Every field of the sections that ConfigRepository stores field by field, set to a value other than its default. A
 * field without a default is always encoded, so [ConfigSectionColumnsTest] cannot tell it from its default and the
 * values here differ from the default preset's. Lists are in the order the database returns them: mounts by machine
 * path, passthrough names by name, git credentials by host.
 */
private val everyFieldPreset = testSavePresetRequest(name = "every-field").copy(
    main = MainConfig(
        datasetType = DatasetType.JSON,
        vcs = VcsId.GITHUB,
        issueSystem = IssueSystem(IssueSystemId.JIRA, url = "https://issues.example.com/jira/"),
        codeChangeType = CodeChangeType.COMMIT,
        codeChangeCutoffMonths = 7,
        artifacts = ArtifactsConfig(tag = "every-field", rootString = "build/artifacts"),
    ),
    docker = DockerConfig(
        image = DockerImageConfig(
            dockerfileDirectory = "docker/every-field/",
            dockerImageTag = "benchmark-agent-env-every-field",
            agentExplanation = "Run the tests with ./gradlew test.",
            buildPlatform = "linux/amd64",
        ),
        mounts = listOf(
            MountConfig(machinePath = "build/cache", containerPath = "/root/.cache", createIfNotExists = true),
            MountConfig(machinePath = "every-field-cache", containerPath = "/home/agent/.cache", createIfNotExists = false, type = MountType.VOLUME),
        ),
        postCloneScript = "docker/post_clone_scripts/every-field.sh",
        isDockerInDocker = true,
        repositoryInImage = true,
        envPassthrough = listOf("EXAMPLE_CLIENT_ID", "EXAMPLE_CLIENT_SECRET"),
        skipContainerValidation = true,
        bazelTestlogs = "out/bazel-testlogs",
        gitCredentials = listOf(
            GitCredentialConfig(host = "git.example.invalid", usernameEnv = "EXAMPLE_CLIENT_ID", passwordEnv = "EXAMPLE_CLIENT_SECRET"),
        ),
    ),
    executionValidation = ExecutionValidationConfig(
        cloneMethod = CloneMethod.SSH,
        validationStrategy = ValidationStrategy.BUILDABLE_CHECK,
        imageSaver = ImageSavingConfig(
            method = ImageSavingMethod.PUSH,
            registryConfig = DockerRegistryConfig(
                registry = "registry.example.invalid",
                repository = "registry.example.invalid/every-field/containers",
                credentials = DockerRegistryCredentialType.GAR,
            ),
            tag = "every-field",
        ),
        maxRepairAttempts = 5,
        cacheHousekeeping = CacheHousekeepingConfig(
            enabled = true,
            reserveGb = 30.0,
            helperImage = "ubuntu:22.04",
            targets = listOf(
                CacheTargetConfig(
                    name = "bazel",
                    volume = "every-field-cache",
                    subdir = "bazel",
                    exclude = listOf("bazel/cache"),
                    maxGb = 20.0,
                    cleanup = "docker/cleanup/bazel.sh",
                ),
                CacheTargetConfig(name = "images", docker = DockerDataKind.IMAGES, stopWhenOver = false),
                CacheTargetConfig(name = "scratch", path = "~/.cache/scratch"),
            ),
        ),
        executionTimeoutMinutes = 200,
    ),
    taskGeneration = TaskGenerationConfig(fetchVersion = true),
)
