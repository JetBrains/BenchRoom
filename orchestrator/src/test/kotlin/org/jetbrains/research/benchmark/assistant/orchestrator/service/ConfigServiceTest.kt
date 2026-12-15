package org.jetbrains.research.benchmark.assistant.orchestrator.service
import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.testCollection
import org.jetbrains.research.benchmark.assistant.orchestrator.testCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.UserRepository

import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.Preset
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.PresetSections
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.common.model.domain.PipelineRunParameters
import org.jetbrains.research.benchmark.assistant.common.model.domain.SearchParameters
import org.jetbrains.research.benchmark.assistant.common.model.domain.ValidationParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.CollectionRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.ConfigFiltersTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.ConfigRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.ConfigsTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.DockerEnvPassthroughTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.ExecutionValidationConfigsTable
import org.jetbrains.research.benchmark.assistant.orchestrator.testCacheHousekeepingConfig
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.PipelineRunRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.repositoryInImageDockerConfig
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.jetbrains.research.benchmark.assistant.orchestrator.testSavePresetRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.createPresetFromRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.updatePresetFromRequest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ConfigServiceTest {

    private lateinit var userRepo: UserRepository
    private lateinit var policy: VisibilityPolicy
    private lateinit var tester: CallerIdentity.User

    private lateinit var configRepo: ConfigRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var runRepo: PipelineRunRepository
    private lateinit var service: OrchestratorService

    companion object {
        private const val PRESET_NAME = "my-preset"
        private const val COLLECTION_TAG = "my-collection-tag"
        private const val DOCKERFILE_DIR = "docker/python/"
        private const val DOCKER_IMAGE_TAG = "benchmark-agent-env-python"
        private const val REGISTRY_ADDRESS = "test.registry.com"
        private const val REPOSITORY_ADDRESS = "test.registry.com/repo"

        @JvmStatic
        @BeforeAll
        fun setUpDatabase() {
            Database.connect(SingleConnectionDataSource())
        }
    }

    @BeforeEach
    fun setUp() {
        resetDatabase()
        userRepo = UserRepository(Dispatchers.IO)
        policy = SharedPoolVisibilityPolicy(userRepo, SHARED_OWNER_EMAIL)
        tester = runBlocking { testCaller(userRepo) }
        configRepo = ConfigRepository(dispatcher = Dispatchers.IO)
        collectionRepo = CollectionRepository(dispatcher = Dispatchers.IO)
        runRepo = PipelineRunRepository(dispatcher = Dispatchers.IO)
        service = orchestratorService()
    }

    @Test
    fun `create preset succeeds`() = runTest {
        val result = service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME, description = "A description"))

        assertIs<ServiceResult.Success<Preset>>(result)
        val preset = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester)))
        assertNotNull(preset.value.id)
        assertEquals(PRESET_NAME, preset.value.name)
        assertEquals("A description", preset.value.description)
    }

    @Test
    fun `create preset rejects duplicate name`() = runTest {
        service.createPresetFromRequest(tester, testSavePresetRequest(name = "duplicate-config"))
        val result = service.createPresetFromRequest(tester, testSavePresetRequest(name = "duplicate-config", description = "Another description"))

        assertIs<ServiceResult.Error>(result)
    }

    @Test
    fun `create preset rejects invalid preset payload`() = runTest {
        val result = service.createPresetFromRequest(tester, testSavePresetRequest(name = "   "))

        assertIs<ServiceResult.Error>(result)
    }

    @Test
    fun `create preset persists main config fields`() = runTest {
        val main = MainConfig(
            datasetType = DatasetType.JSON,
            vcs = VcsId.GITHUB,
            issueSystem = IssueSystem(IssueSystemId.JIRA, "https://jira.example.com/"),
            codeChangeType = CodeChangeType.PR,
            codeChangeCutoffMonths = 12,
        )

        service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME).copy(main = main))

        val preset = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value
        assertEquals(VcsId.GITHUB, preset.main.vcs)
        assertEquals(IssueSystemId.JIRA, preset.main.issueSystem.provider)
        assertEquals("https://jira.example.com/", preset.main.issueSystem.jiraUrl)
        assertEquals(CodeChangeType.PR, preset.main.codeChangeType)
        assertEquals(12, preset.main.codeChangeCutoffMonths)
    }

    @Test
    fun `create preset persists execution validation config fields`() = runTest {
        val executionValidation = ExecutionValidationConfig(
            cloneMethod = CloneMethod.HTTP,
            validationStrategy = ValidationStrategy.BUILDABLE_CHECK,
            imageSaver = ImageSavingConfig(
                method = ImageSavingMethod.PUSH,
                registryConfig = DockerRegistryConfig(
                    credentials = DockerRegistryCredentialType.GAR,
                    registry = REGISTRY_ADDRESS,
                    repository = REPOSITORY_ADDRESS,
                ),
                tag = "latest"
            ),
            maxRepairAttempts = 5,
        )

        service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME).copy(executionValidation = executionValidation))

        val preset = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value
        assertEquals(CloneMethod.HTTP, preset.executionValidation.cloneMethod)
        assertEquals(ValidationStrategy.BUILDABLE_CHECK, preset.executionValidation.validationStrategy)
        assertEquals(ImageSavingMethod.PUSH, preset.executionValidation.imageSaver.method)
        assertEquals(REGISTRY_ADDRESS, preset.executionValidation.imageSaver.registryConfig.registry)
        assertEquals(REPOSITORY_ADDRESS, preset.executionValidation.imageSaver.registryConfig.repository)
        assertEquals(5, preset.executionValidation.maxRepairAttempts)
    }

    @Test
    fun `create preset persists cache housekeeping`() = runTest {
        service.createPresetFromRequest(tester, cacheHousekeepingPresetRequest())

        val preset = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value
        assertEquals(testCacheHousekeepingConfig(), preset.executionValidation)
    }

    @Test
    fun `a stored preset without cache housekeeping reads it back switched off`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(service.createPresetFromRequest(tester, cacheHousekeepingPresetRequest())).value
        transaction {
            ExecutionValidationConfigsTable.update({ ExecutionValidationConfigsTable.configId eq created.id }) {
                it[cacheHousekeeping] = null
            }
        }

        val preset = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value
        assertEquals(CacheHousekeepingConfig(), preset.executionValidation.cacheHousekeeping)
    }

    @Test
    fun `a preset whose cache housekeeping cleans a volume it does not mount is not created`() = runTest {
        val request = cacheHousekeepingPresetRequest().copy(docker = repositoryInImageDockerConfig().copy(mounts = emptyList()))

        val result = service.createPresetFromRequest(tester, request)

        val error = assertIs<ServiceResult.Error>(result)
        assertEquals(ErrorKind.Invalid, error.kind)
        assertEquals(
            "Cache housekeeping: target build-cache cleans the Docker volume example-validation-cache, which is not one of " +
                "the preset's volume mounts",
            error.message,
        )
        assertIs<ServiceResult.Error>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester)))
    }

    @Test
    fun `an update that drops the volume its cache housekeeping cleans is refused and leaves the preset as it was`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(service.createPresetFromRequest(tester, cacheHousekeepingPresetRequest())).value
        val docker = repositoryInImageDockerConfig()
        val withoutVolume = docker.copy(mounts = docker.mounts.filter { it.type != MountType.VOLUME })

        val result = service.updatePresetFromRequest(created.id, cacheHousekeepingPresetRequest().copy(docker = withoutVolume), policy.scopeFor(tester))

        assertEquals(ErrorKind.Invalid, assertIs<ServiceResult.Error>(result).kind)
        val stored = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value
        assertEquals(created.docker, stored.docker)
    }

    @Test
    fun `cache housekeeping that is switched off is not checked`() = runTest {
        val housekeeping = testCacheHousekeepingConfig()
        val request = cacheHousekeepingPresetRequest().copy(
            executionValidation = housekeeping.copy(cacheHousekeeping = housekeeping.cacheHousekeeping.copy(enabled = false)),
            docker = repositoryInImageDockerConfig().copy(mounts = emptyList()),
        )

        assertIs<ServiceResult.Success<Preset>>(service.createPresetFromRequest(tester, request))
    }

    @Test
    fun `create preset persists docker config fields`() = runTest {
        val docker = DockerConfig(
            image = DockerImageConfig(
                dockerfileDirectory = DOCKERFILE_DIR,
                dockerImageTag = DOCKER_IMAGE_TAG,
                agentExplanation = "Python environment",
                buildPlatform = "linux/amd64",
            ),
            mounts = listOf(
                MountConfig(machinePath = "build/cache", containerPath = "/root/.cache", createIfNotExists = true),
            ),
            postCloneScript = "pip install -r requirements.txt",
            isDockerInDocker = true,
        )

        service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME).copy(docker = docker))

        val preset = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value
        assertEquals(DOCKERFILE_DIR, preset.docker.image.dockerfileDirectory)
        assertEquals(DOCKER_IMAGE_TAG, preset.docker.image.dockerImageTag)
        assertEquals("Python environment", preset.docker.image.agentExplanation)
        assertEquals("linux/amd64", preset.docker.image.buildPlatform)
        assertEquals("pip install -r requirements.txt", preset.docker.postCloneScript)
        assertTrue(preset.docker.isDockerInDocker)
        assertEquals(1, preset.docker.mounts.size)
        assertEquals("build/cache", preset.docker.mounts[0].machinePath)
        assertEquals("/root/.cache", preset.docker.mounts[0].containerPath)
        assertTrue(preset.docker.mounts[0].createIfNotExists)
    }

    @Test
    fun `create preset persists the docker fields of an image that contains the repository`() = runTest {
        val docker = repositoryInImageDockerConfig()

        service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME).copy(docker = docker))

        val preset = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value
        assertEquals(docker, preset.docker)
    }

    @Test
    fun `update preset replaces the docker fields of an image that contains the repository`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME).copy(docker = repositoryInImageDockerConfig()))
        ).value
        // One passthrough name fewer and another credential host: equality on the reloaded lists also proves the old
        // rows were removed.
        val newDocker = repositoryInImageDockerConfig().copy(
            mounts = listOf(MountConfig(machinePath = "other-cache", containerPath = "/home/agent/.cache", createIfNotExists = false, type = MountType.VOLUME)),
            envPassthrough = listOf("EXAMPLE_CLIENT_ID"),
            gitCredentials = listOf(GitCredentialConfig(host = "github.com", usernameEnv = "GITHUB_USER", passwordEnv = "GITHUB_TOKEN")),
            skipContainerValidation = false,
            bazelTestlogs = null,
        )

        service.updatePresetFromRequest(created.id, testSavePresetRequest(name = PRESET_NAME).copy(docker = newDocker), policy.scopeFor(tester))

        val reloaded = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value
        assertEquals(newDocker, reloaded.docker)
        assertEquals(listOf("EXAMPLE_CLIENT_ID"), passthroughRows(created.id))
    }

    @Test
    fun `env passthrough names are stored as one row per name`() = runTest {
        val withNames = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME).copy(docker = repositoryInImageDockerConfig()))
        ).value
        val withoutNames = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = "other-config"))
        ).value

        assertEquals(listOf("EXAMPLE_CLIENT_ID", "EXAMPLE_CLIENT_SECRET"), passthroughRows(withNames.id))
        assertEquals(emptyList(), passthroughRows(withoutNames.id))
    }

    @Test
    fun `a repeated env passthrough name is stored once`() = runTest {
        val docker = repositoryInImageDockerConfig().copy(envPassthrough = listOf("EXAMPLE_CLIENT_SECRET", "EXAMPLE_CLIENT_ID", "EXAMPLE_CLIENT_SECRET"))

        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME).copy(docker = docker))
        ).value

        assertEquals(listOf("EXAMPLE_CLIENT_ID", "EXAMPLE_CLIENT_SECRET"), passthroughRows(created.id))
        val reloaded = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value
        assertEquals(listOf("EXAMPLE_CLIENT_ID", "EXAMPLE_CLIENT_SECRET"), reloaded.docker.envPassthrough)
    }

    @Test
    fun `delete preset deletes its env passthrough rows`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME).copy(docker = repositoryInImageDockerConfig()))
        ).value

        assertIs<ServiceResult.Success<Unit>>(service.deletePreset(created.id, policy.scopeFor(tester)))

        assertEquals(emptyList(), passthroughRows(created.id))
    }

    @Test
    fun `a run config copy has its own env passthrough rows, kept when the preset is deleted`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME).copy(docker = repositoryInImageDockerConfig()))
        ).value
        val snapshotId = assertNotNull(configRepo.copyIntoRunConfig(created.id, ownerId = tester.id))

        service.deletePreset(created.id, policy.scopeFor(tester))

        assertEquals(listOf("EXAMPLE_CLIENT_ID", "EXAMPLE_CLIENT_SECRET"), passthroughRows(snapshotId))
    }


    @Test
    fun `create preset persists task generation config fields`() = runTest {
        val taskGeneration = TaskGenerationConfig(fetchVersion = true)

        service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME).copy(taskGeneration = taskGeneration))

        val preset = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value
        assertTrue(preset.taskGeneration.fetchVersion)
    }


    @Test
    fun `update preset replaces base fields and sections`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value

        val newRequest = testSavePresetRequest(name = "renamed-config", description = "updated description")
            .copy(taskGeneration = TaskGenerationConfig(fetchVersion = true))
        val updated = assertIs<ServiceResult.Success<Preset>>(service.updatePresetFromRequest(created.id, newRequest, policy.scopeFor(tester))).value

        assertEquals(created.id, updated.id)
        assertEquals("renamed-config", updated.name)
        val reloaded = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName("renamed-config", policy.scopeFor(tester))).value
        assertEquals(created.id, reloaded.id)
        assertEquals("updated description", reloaded.description)
        assertTrue(reloaded.taskGeneration.fetchVersion)
        assertIs<ServiceResult.Error>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester)))
    }

    @Test
    fun `update preset replaces search filters in all three sections`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value
        val request = testSavePresetRequest(name = PRESET_NAME)
        // Every changed value differs from the created config's, so stale filter rows surviving
        // the update would fail the whole-object equality below.
        val newRepoSearch = request.repoSearch.copy(
            languageFilter = LanguageFilterConfig(enabled = true, language = "Java"),
            englishLanguageFilter = EnglishLanguageFilterConfig(enabled = false),
            starCountFilter = StarCountFilterConfig(enabled = true, minStars = 500, maxStars = 20_000),
            isArchivedFilter = IsArchivedFilterConfig(enabled = false),
            containsFileFilter = ContainsFileFilterConfig(
                enabled = true,
                containsAllFiles = listOf("pom.xml"),
                containsAtLeastOneFiles = listOf("src/main/java", "src/main/kotlin"),
            ),
            hasDependencyFilter = HasDependencyFilterConfig(
                enabled = true,
                hasAllDependencies = listOf("io.ktor:ktor-server-core"),
                hasAtLeastOneDependencies = listOf("org.jetbrains.exposed:exposed-core"),
            ),
            hasParentDependencyFilter = HasParentDependencyFilterConfig(
                enabled = true,
                hasAtLeastOneParentDependencies = listOf("org.springframework.boot:spring-boot-starter-parent"),
            ),
            testFileCountFilter = TestFileCountFilterConfig(enabled = true, minTestFiles = 10),
            productionCodeFilter = ProductionCodeFilterConfig(enabled = false),
            topicFilter = TopicFilterConfig(enabled = true, topic = "database"),
            fileContentMatchesFilter = FileContentMatchesFilterConfig(
                enabled = true,
                filePathSuffixes = listOf("build.gradle.kts"),
                requiredGroups = listOf(listOf("io\\.ktor", "spring-boot"), listOf("postgresql")),
                maxFilesToRead = 5,
                maxDepth = 3,
            ),
        )
        val newCommitSearch = request.commitSearch.copy(
            complexityFilter = ComplexityCommitFilterConfig(enabled = true, maxFiles = 5),
            hasCodeFileFilter = HasCodeFileCommitFilterConfig(enabled = true, fileExtensions = listOf(".java")),
            hasTestFileFilter = HasTestFileCommitFilterConfig(enabled = false, fileExtensions = emptyList()),
            fullyResolvesIssueFilter = FullyResolvesIssueCommitFilterConfig(enabled = true),
            hasSingleParentFilter = HasSingleParentFilterConfig(enabled = false),
        )
        val newPrSearch = request.prSearch.copy(
            complexityFilter = ComplexityFilterConfig(enabled = false, maxFiles = 100),
            testUpdatedAPIsFilter = TestUpdatedAPIsFilterConfig(enabled = false),
        )

        service.updatePresetFromRequest(
            created.id,
            request.copy(commitSearch = newCommitSearch, prSearch = newPrSearch, repoSearch = newRepoSearch),
            policy.scopeFor(tester),
        )

        val reloaded = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value
        assertEquals(newRepoSearch, reloaded.repoSearch)
        assertEquals(newCommitSearch, reloaded.commitSearch)
        assertEquals(newPrSearch, reloaded.prSearch)
    }

    @Test
    fun `update preset replaces main config fields`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value
        val newMain = MainConfig(
            vcs = VcsId.GITHUB,
            issueSystem = IssueSystem(IssueSystemId.YOUTRACK),
            codeChangeType = CodeChangeType.COMMIT,
            codeChangeCutoffMonths = 6,
        )

        service.updatePresetFromRequest(created.id, testSavePresetRequest(name = PRESET_NAME).copy(main = newMain), policy.scopeFor(tester))

        val main = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value.main
        assertEquals(VcsId.GITHUB, main.vcs)
        assertEquals(IssueSystemId.YOUTRACK, main.issueSystem.provider)
        assertEquals(CodeChangeType.COMMIT, main.codeChangeType)
        assertEquals(6, main.codeChangeCutoffMonths)
    }

    @Test
    fun `update preset replaces docker config and mounts`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value
        val newDocker = DockerConfig(
            image = DockerImageConfig(
                dockerfileDirectory = DOCKERFILE_DIR,
                dockerImageTag = DOCKER_IMAGE_TAG,
                agentExplanation = "Python environment",
                buildPlatform = "linux/arm64",
            ),
            // The created config has three mounts; equality on the reloaded list also proves the
            // old rows were removed, not merely appended to.
            mounts = listOf(
                MountConfig(machinePath = "build/pip-cache", containerPath = "/root/.cache/pip", createIfNotExists = true),
                MountConfig(machinePath = "build/venvs", containerPath = "/root/.venvs", createIfNotExists = false),
            ),
            postCloneScript = "pip install -r requirements.txt",
            isDockerInDocker = true,
        )

        service.updatePresetFromRequest(created.id, testSavePresetRequest(name = PRESET_NAME).copy(docker = newDocker), policy.scopeFor(tester))

        val reloaded = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value
        assertEquals(newDocker, reloaded.docker)
    }

    @Test
    fun `update preset replaces execution validation config`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value
        val newExecutionValidation = ExecutionValidationConfig(
            cloneMethod = CloneMethod.SSH,
            validationStrategy = ValidationStrategy.BUILDABLE_CHECK,
            imageSaver = ImageSavingConfig(
                method = ImageSavingMethod.COMMIT_AND_PUSH,
                registryConfig = DockerRegistryConfig(
                    registry = "ghcr.io",
                    repository = "ghcr.io/org/images",
                    credentials = DockerRegistryCredentialType.GAR,
                ),
                tag = "v2",
            ),
            maxRepairAttempts = 1,
        )

        service.updatePresetFromRequest(
            created.id,
            testSavePresetRequest(name = PRESET_NAME).copy(executionValidation = newExecutionValidation),
            policy.scopeFor(tester),
        )

        val reloaded = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value
        assertEquals(newExecutionValidation, reloaded.executionValidation)
    }


    @Test
    fun `update preset keeps its own name`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value

        val result = service.updatePresetFromRequest(created.id, testSavePresetRequest(name = PRESET_NAME, description = "new"), policy.scopeFor(tester))

        val updated = assertIs<ServiceResult.Success<Preset>>(result).value
        assertEquals("new", updated.description)
    }

    @Test
    fun `renaming a preset changes only its name`() = runTest {
        val request = testSavePresetRequest(name = PRESET_NAME, description = "unchanged")
        val created = assertIs<ServiceResult.Success<Preset>>(service.createPresetFromRequest(tester, request)).value
        val before = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value
        val filtersBefore = readFilterRows(created.id)

        service.updatePresetFromRequest(created.id, request.copy(name = "renamed-config"), policy.scopeFor(tester))

        val after = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName("renamed-config", policy.scopeFor(tester))).value
        assertIs<ServiceResult.Error>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester)))
        assertEquals(before.id, after.id)
        assertEquals(before.createdAt, after.createdAt)
        assertEquals("renamed-config", after.name)
        // Comparing two persisted views keeps the assertion insensitive to run-level overrides
        // while still covering every stored value of every section.
        assertEquals(before.description, after.description)
        assertEquals(before.main, after.main)
        assertEquals(before.commitSearch, after.commitSearch)
        assertEquals(before.prSearch, after.prSearch)
        assertEquals(before.repoSearch, after.repoSearch)
        assertEquals(before.taskGeneration, after.taskGeneration)
        assertEquals(before.executionValidation, after.executionValidation)
        assertEquals(before.docker, after.docker)

        // Filter rows are rewritten on update (their row UUIDs may change), but they must stay
        // attached to the same config and carry identical contents.
        val filtersAfter = readFilterRows(created.id)
        assertEquals(filtersBefore, filtersAfter)
    }

    /** Reads the persisted filter rows for [configId] as filterName -> parametersJson. */
    private fun readFilterRows(configId: String): Map<String, String?> = transaction {
        ConfigFiltersTable
            .selectAll()
            .where { ConfigFiltersTable.configId eq configId }
            .associate { it[ConfigFiltersTable.filterName] to it[ConfigFiltersTable.parametersJson] }
    }

    @Test
    fun `update preset rejects name of another preset`() = runTest {
        service.createPresetFromRequest(tester, testSavePresetRequest(name = "other-config"))
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value

        val result = service.updatePresetFromRequest(created.id, testSavePresetRequest(name = "other-config"), policy.scopeFor(tester))

        assertIs<ServiceResult.Error>(result)
    }

    @Test
    fun `update preset rejects blank name`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value

        val result = service.updatePresetFromRequest(created.id, testSavePresetRequest(name = "   "), policy.scopeFor(tester))

        assertIs<ServiceResult.Error>(result)
    }

    @Test
    fun `update preset returns error when id not found`() = runTest {
        val result = service.updatePresetFromRequest("nonexistent-id", testSavePresetRequest(name = PRESET_NAME), policy.scopeFor(tester))

        assertIs<ServiceResult.Error>(result)
    }

    @Test
    fun `deleted preset is not fetchable by name`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value

        assertIs<ServiceResult.Success<Unit>>(service.deletePreset(created.id, policy.scopeFor(tester)))

        assertIs<ServiceResult.Error>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester)))
    }

    @Test
    fun `delete preset frees its name for a new preset`() = runTest {
        val deleted = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value
        service.deletePreset(deleted.id, policy.scopeFor(tester))

        val recreated = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value

        val fetched = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value
        assertEquals(recreated.id, fetched.id)
    }

    @Test
    fun `the default-named preset carries no special protection`() = runTest {
        // Run configs are typed to their run, so nothing is padded from a preset named "default"
        // anymore — it is renamable and deletable like any other preset.
        val default = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = "default"))
        ).value

        val renamed = assertIs<ServiceResult.Success<Preset>>(
            service.updatePresetFromRequest(default.id, testSavePresetRequest(name = "renamed-default"), policy.scopeFor(tester))
        ).value
        assertEquals("renamed-default", renamed.name)

        assertIs<ServiceResult.Success<Unit>>(service.deletePreset(default.id, policy.scopeFor(tester)))
    }


    @Test
    fun `delete preset removes it from listings`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value
        service.createPresetFromRequest(tester, testSavePresetRequest(name = "other-config"))

        service.deletePreset(created.id, policy.scopeFor(tester))

        val configs = assertIs<ServiceResult.Success<List<Preset>>>(service.listPresets(policy.scopeFor(tester))).value
        assertTrue(configs.none { it.id == created.id })
        assertTrue(configs.any { it.name == "other-config" })
    }

    @Test
    fun `delete preset returns error when id not found`() = runTest {
        val result = service.deletePreset("nonexistent-id", policy.scopeFor(tester))

        assertIs<ServiceResult.Error>(result)
    }

    @Test
    fun `delete preset returns error when already deleted`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value
        assertIs<ServiceResult.Success<Unit>>(service.deletePreset(created.id, policy.scopeFor(tester)))

        val result = service.deletePreset(created.id, policy.scopeFor(tester))

        assertIs<ServiceResult.Error>(result)
    }

    @Test
    fun `update preset rejects a snapshot`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME, description = "original"))
        ).value
        val snapshotId = assertNotNull(configRepo.copyIntoRunConfig(created.id, ownerId = tester.id))
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        val runId = runRepo.createNewRun(
            params = PipelineRunParameters(
                presetName = PRESET_NAME,
                searchParameters = SearchParameters(maxTasksToFind = 1),
                validationParameters = null,
            ),
            collectionId = collection.id,
            configId = snapshotId,
            runType = RunType.SEARCH,
            ownerId = tester.id,
        )

        val result = service.updatePresetFromRequest(
            snapshotId,
            testSavePresetRequest(name = "renamed-snapshot", description = "tweaked"),
            policy.scopeFor(tester),
        )

        assertIs<ServiceResult.Error>(result)
        val resolved = assertIs<ServiceResult.Success<RunConfig>>(
            service.getConfigByPipelineRunId(runId, policy.scopeFor(tester))
        ).value
        assertEquals(PRESET_NAME, resolved.name)
        assertEquals("original", resolved.description)
    }

    @Test
    fun `delete preset rejects a snapshot`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value
        val snapshotId = assertNotNull(configRepo.copyIntoRunConfig(created.id, ownerId = tester.id))
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        val runId = runRepo.createNewRun(
            params = PipelineRunParameters(
                presetName = PRESET_NAME,
                searchParameters = SearchParameters(maxTasksToFind = 1),
                validationParameters = null,
            ),
            collectionId = collection.id,
            configId = snapshotId,
            runType = RunType.SEARCH,
            ownerId = tester.id,
        )

        assertIs<ServiceResult.Error>(service.deletePreset(snapshotId, policy.scopeFor(tester)))

        assertEquals(1, transaction {
            ConfigsTable.selectAll().where { ConfigsTable.id eq snapshotId }.count()
        })
        assertIs<ServiceResult.Success<RunConfig>>(service.getConfigByPipelineRunId(runId, policy.scopeFor(tester)))
    }

    @Test
    fun `run config stays resolvable through its snapshot after the preset is deleted`() = runTest {
        val created = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value
        val snapshotId = assertNotNull(configRepo.copyIntoRunConfig(created.id, ownerId = tester.id))
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        val runId = runRepo.createNewRun(
            params = PipelineRunParameters(
                presetName = PRESET_NAME,
                searchParameters = SearchParameters(maxTasksToFind = 1),
                validationParameters = null,
            ),
            collectionId = collection.id,
            configId = snapshotId,
            runType = RunType.SEARCH,
            ownerId = tester.id,
        )

        assertIs<ServiceResult.Success<Unit>>(service.deletePreset(created.id, policy.scopeFor(tester)))

        val resolved = assertIs<ServiceResult.Success<RunConfig>>(
            service.getConfigByPipelineRunId(runId, policy.scopeFor(tester))
        ).value
        assertEquals(PRESET_NAME, resolved.name)
    }

    @Test
    fun `find by pipeline run id returns separate parameters from pipeline run`() = runTest {
        val config = assertIs<ServiceResult.Success<Preset>>(service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))).value
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        val runId = runRepo.createNewRun(
            params = PipelineRunParameters(
                presetName = PRESET_NAME,
                searchParameters = SearchParameters(maxTasksToFind = 42),
                validationParameters = ValidationParameters(
                    maxTasksToValidate = 17,
                    maxParallelTeamCityBuilds = 5,
                ),
                specificCommitHashes = listOf("abc123"),
                specificPrNumbers = listOf(7, 8),
                specificRepoIdentifiers = listOf("owner/repo"),
            ),
            collectionId = collection.id,
            configId = config.id,
            runType = RunType.SEARCH,
            ownerId = tester.id,
        )

        val result = assertIs<ServiceResult.Success<RunConfig>>(service.getConfigByPipelineRunId(runId, policy.scopeFor(tester))).value

        assertEquals(42, result.params.maxTasksToFind)
        assertEquals(17, result.params.maxTasksToValidate)
        assertEquals(listOf("abc123"), result.params.specificCommitHashes)
        assertEquals(listOf(7, 8), result.params.specificPrNumbers)
        assertEquals(listOf("owner/repo"), result.params.specificRepoIdentifiers)
        val searchResult = assertIs<SearchRunConfig>(result)
        val commitSearch = assertIs<CommitSearchConfig.SpecificCommits>(searchResult.commitSearch)
        assertEquals(listOf("abc123"), commitSearch.commitHashes)
        val prSearch = assertIs<PRSearchConfig.SpecificPRs>(searchResult.prSearch)
        assertEquals(listOf(7, 8), prSearch.prNumbers)
        val repoSearch = assertIs<RepoSearchConfig.SpecificRepositories>(searchResult.repoSearch)
        assertEquals(listOf(RepositoryIdentifier(owner = "owner", name = "repo")), repoSearch.repositories)
    }

    @Test
    fun `find by pipeline run id returns validation parameters from pipeline run`() = runTest {
        val config = assertIs<ServiceResult.Success<Preset>>(service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))).value
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        val runId = runRepo.createNewRun(
            params = PipelineRunParameters(
                presetName = PRESET_NAME,
                searchParameters = null,
                validationParameters = ValidationParameters(
                    maxTasksToValidate = 17,
                    maxParallelTeamCityBuilds = 5,
                ),
            ),
            collectionId = collection.id,
            configId = config.id,
            runType = RunType.VALIDATION,
            ownerId = tester.id,
        )

        val result = assertIs<ServiceResult.Success<RunConfig>>(service.getConfigByPipelineRunId(runId, policy.scopeFor(tester))).value

        val validationResult = assertIs<ValidationRunConfig>(result)
        assertEquals(17, validationResult.params.maxTasksToValidate)
    }

    @Test
    fun `find by pipeline run id treats null max tasks to validate as validate all`() = runTest {
        val config = assertIs<ServiceResult.Success<Preset>>(service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))).value
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        val runId = runRepo.createNewRun(
            params = PipelineRunParameters(
                presetName = PRESET_NAME,
                searchParameters = null,
                validationParameters = ValidationParameters(
                    maxTasksToValidate = null,
                    maxParallelTeamCityBuilds = 1,
                ),
            ),
            collectionId = collection.id,
            configId = config.id,
            runType = RunType.VALIDATION,
            ownerId = tester.id,
        )

        val result = assertIs<ServiceResult.Success<RunConfig>>(service.getConfigByPipelineRunId(runId, policy.scopeFor(tester))).value

        // An empty "Max tasks to validate" field (null) must mean "validate all pending tasks",
        // not 0 — which would make the pipeline's ExecutionProcess stop before validating anything.
        assertEquals(Int.MAX_VALUE, result.params.maxTasksToValidate)
        assertEquals(0, result.params.maxTasksToFind)
        assertEquals("dataset", result.params.datasetPath)
        assertEquals(emptyList(), result.params.specificRepoIdentifiers)
        assertEquals(emptyList(), result.params.specificPrNumbers)
        assertEquals(emptyList(), result.params.specificCommitHashes)
    }

    @Test
    fun `run config serializes with a type discriminator and decodes back to its variant`() = runTest {
        // The pipeline deserializes GET /api/runs/{id}/config responses as the sealed
        // RunConfig. That only works when the JSON carries the "type" discriminator, which
        // kotlinx emits only when the value is serialized AS RunConfig (the static type at the
        // endpoint's respond call) — this test locks in both directions of that contract.
        val scope = policy.scopeFor(tester)
        val config = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        val json = Json { ignoreUnknownKeys = true }

        val searchRunId = runRepo.createNewRun(
            params = PipelineRunParameters(
                presetName = PRESET_NAME,
                searchParameters = SearchParameters(maxTasksToFind = 1),
                validationParameters = null,
            ),
            collectionId = collection.id,
            configId = config.id,
            runType = RunType.SEARCH,
            ownerId = tester.id,
        )
        val searchConfig = assertNotNull(configRepo.findByPipelineRunId(searchRunId, scope))
        val searchJson = json.encodeToString<RunConfig>(searchConfig)
        assertTrue("\"type\":\"search\"" in searchJson, "discriminator missing in: ${searchJson.take(100)}")
        assertIs<SearchRunConfig>(json.decodeFromString<RunConfig>(searchJson))

        val validationRunId = runRepo.createNewRun(
            params = PipelineRunParameters(
                presetName = PRESET_NAME,
                searchParameters = null,
                validationParameters = ValidationParameters(
                    maxTasksToValidate = 1,
                    maxParallelTeamCityBuilds = 1,
                ),
            ),
            collectionId = collection.id,
            configId = config.id,
            runType = RunType.VALIDATION,
            ownerId = tester.id,
        )
        val validationConfig = assertNotNull(configRepo.findByPipelineRunId(validationRunId, scope))
        val validationJson = json.encodeToString<RunConfig>(validationConfig)
        assertTrue("\"type\":\"validation\"" in validationJson)
        assertIs<ValidationRunConfig>(json.decodeFromString<RunConfig>(validationJson))

        val searchValidateRunId = runRepo.createNewRun(
            params = PipelineRunParameters(
                presetName = PRESET_NAME,
                searchParameters = SearchParameters(maxTasksToFind = 1),
                validationParameters = ValidationParameters(
                    maxTasksToValidate = 1,
                    maxParallelTeamCityBuilds = 1,
                ),
            ),
            collectionId = collection.id,
            configId = config.id,
            runType = RunType.SEARCH_VALIDATE,
            ownerId = tester.id,
        )
        val searchValidateConfig = assertNotNull(configRepo.findByPipelineRunId(searchValidateRunId, scope))
        val searchValidateJson = json.encodeToString<RunConfig>(searchValidateConfig)
        assertTrue("\"type\":\"search_validate\"" in searchValidateJson)
        assertIs<SearchValidateRunConfig>(json.decodeFromString<RunConfig>(searchValidateJson))
    }

    @Test
    fun `find by pipeline run id returns both section groups for a search-validate run`() = runTest {
        val config = assertIs<ServiceResult.Success<Preset>>(
            service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))
        ).value
        val collection = collectionRepo.testCollection(COLLECTION_TAG, tester)
        val runId = runRepo.createNewRun(
            params = PipelineRunParameters(
                presetName = PRESET_NAME,
                searchParameters = SearchParameters(maxTasksToFind = 42),
                validationParameters = ValidationParameters(
                    maxTasksToValidate = 17,
                    maxParallelTeamCityBuilds = 5,
                ),
                specificPrNumbers = listOf(7, 8),
            ),
            collectionId = collection.id,
            configId = config.id,
            runType = RunType.SEARCH_VALIDATE,
            ownerId = tester.id,
        )

        val result = assertIs<ServiceResult.Success<RunConfig>>(service.getConfigByPipelineRunId(runId, policy.scopeFor(tester))).value

        // A run covering both stages must resolve the search AND validation sections from one
        // config, so a single invocation can load both without a second fetch.
        val bothStages = assertIs<SearchValidateRunConfig>(result)
        assertEquals(42, bothStages.params.maxTasksToFind)
        assertEquals(17, bothStages.params.maxTasksToValidate)
        assertEquals("docker/jvm/", bothStages.docker.image.dockerfileDirectory)
        val prSearch = assertIs<PRSearchConfig.SpecificPRs>(bothStages.prSearch)
        assertEquals(listOf(7, 8), prSearch.prNumbers)
    }

    @Test
    fun `find by name returns a preset with generic search sections`() = runTest {
        service.createPresetFromRequest(tester, testSavePresetRequest(name = PRESET_NAME))

        val result = assertIs<ServiceResult.Success<Preset>>(service.getPresetByName(PRESET_NAME, policy.scopeFor(tester))).value

        // A preset never carries run-specific selections, so its search sections are the generic
        // (search) variants rather than the SpecificRepositories/SpecificPRs/SpecificCommits ones.
        assertIs<CommitSearchConfig.Search>(result.commitSearch)
        assertIs<PRSearchConfig.Search>(result.prSearch)
        assertIs<RepoSearchConfig.Search>(result.repoSearch)
    }

    @Test
    fun `get preset by name returns error when name not found`() = runTest {
        val result = service.getPresetByName("nonexistent-config", policy.scopeFor(tester))

        assertIs<ServiceResult.Error>(result)
    }

    @Test
    fun `get config by pipeline run id returns error when run id not found`() = runTest {
        val result = service.getConfigByPipelineRunId("nonexistent-run-id", policy.scopeFor(tester))

        assertIs<ServiceResult.Error>(result)
    }

    private fun cacheHousekeepingPresetRequest() = testSavePresetRequest(name = PRESET_NAME)
        .copy(executionValidation = testCacheHousekeepingConfig(), docker = repositoryInImageDockerConfig())

    private fun orchestratorService(
        configRepo: ConfigRepository = this.configRepo,
    ) = OrchestratorService(
        runRepo = mockk(relaxed = true),
        batchRepo = mockk(relaxed = true),
        buildRepo = mockk(relaxed = true),
        collectionRepo = mockk(relaxed = true),
        configRepo = configRepo,
        taskInstanceRepo = mockk(relaxed = true),
        executionValidationMemoryRepo = mockk(relaxed = true),
        teamCityClient = mockk(relaxed = true),
    )

    private fun passthroughRows(configId: String): List<String> = transaction {
        DockerEnvPassthroughTable.selectAll().where { DockerEnvPassthroughTable.configId eq configId }
            .map { it[DockerEnvPassthroughTable.name] }
            .sorted()
    }
}
