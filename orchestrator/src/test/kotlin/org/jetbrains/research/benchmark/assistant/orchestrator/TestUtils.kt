package org.jetbrains.research.benchmark.assistant.orchestrator

import org.jetbrains.research.benchmark.assistant.common.model.domain.config.ImageSavingMethod
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.research.benchmark.assistant.common.model.domain.Collection
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.research.benchmark.assistant.common.model.domain.Environment
import org.jetbrains.research.benchmark.assistant.common.model.domain.ExecutionValidationMemoryStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.SWETask
import org.jetbrains.research.benchmark.assistant.common.model.domain.TaskStatus
import org.jetbrains.research.benchmark.assistant.common.model.domain.TestSuite
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.toCallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.*
import org.jetbrains.research.benchmark.assistant.common.model.request.UploadTaskInstancesRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.model.request.SavePresetRequest
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunEnvParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.SecretToken
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.UserRole
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.orchestratorTables
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.TaskInstancesTable
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.*
import org.jetbrains.research.benchmark.assistant.orchestrator.service.OrchestratorService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.ServiceResult
import java.io.PrintWriter
import java.sql.Connection
import java.sql.DriverManager
import java.util.logging.Logger
import javax.sql.DataSource
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Instant

class SingleConnectionDataSource : DataSource {
    private val connection: Connection = object : Connection by DriverManager.getConnection("jdbc:sqlite::memory:") {
        override fun close() { /* keep alive */ }
    }

    override fun getConnection(): Connection = connection
    override fun getConnection(username: String?, password: String?): Connection = connection
    override fun getLogWriter(): PrintWriter? = null
    override fun setLogWriter(out: PrintWriter?) {}
    override fun setLoginTimeout(seconds: Int) {}
    override fun getLoginTimeout(): Int = 0
    override fun getParentLogger(): Logger = Logger.getLogger(SingleConnectionDataSource::class.java.name)
    override fun <T> unwrap(iface: Class<T>?): T = throw UnsupportedOperationException()
    override fun isWrapperFor(iface: Class<*>?): Boolean = false
}

val TEST_ENV_PARAMETERS = RunEnvParameters(
    githubToken = SecretToken("test-github-token"),
    litellmToken = SecretToken("test-litellm-key"),
    litellmBaseUrl = "https://litellm.example.invalid",
)

fun resetDatabase() {
    transaction {
        SchemaUtils.drop(*orchestratorTables.reversedArray())
        SchemaUtils.create(*orchestratorTables)
    }
}

/** Shared-pool owner used by tests that exercise shared ownership. */
const val SHARED_OWNER_EMAIL = "dev@localhost"
const val TEST_BUILD_CONFIG_ID = "example-build-configuration"

/** A provisioned regular user to act as. */
suspend fun testCaller(userRepo: UserRepository, email: String = "tester@example.com"): CallerIdentity.User =
    userRepo.findOrCreate(email).toCallerIdentity()

/** A provisioned user acting with admin rights (the policy only inspects the caller's role). */
suspend fun testAdminCaller(userRepo: UserRepository, email: String = "admin@example.com"): CallerIdentity.User =
    testCaller(userRepo, email).copy(role = UserRole.ADMIN)

/**
 * [owner]'s collection named [tag], created on first use. Production code never reuses a collection
 * by name, but test setups that seed one collection over several helper calls need to get it back.
 */
suspend fun CollectionRepository.testCollection(
    tag: String,
    owner: CallerIdentity.User,
): Collection =
    findByTag(tag, OwnerScope.Owners(listOf(owner.id))).singleOrNull()
        ?: checkNotNull(createIfTagFree(tag, ownerId = owner.id, ownerEmail = owner.email))

private val DefaultConfig = Preset(
    id = "default-config",
    name = "default",
    description = "default config",
    main = MainConfig(
        datasetType = DatasetType.JSON,
        vcs = VcsId.GITHUB,
        issueSystem = IssueSystem(IssueSystemId.GITHUB),
        codeChangeType = CodeChangeType.PR,
        codeChangeCutoffMonths = 24,
    ),
    commitSearch = CommitSearchConfig.Search(
        complexityFilter = ComplexityCommitFilterConfig(enabled = true, maxFiles = 30),
        hasCodeFileFilter = HasCodeFileCommitFilterConfig(enabled = true, fileExtensions = listOf(".kt", ".kts")),
        hasTestFileFilter = HasTestFileCommitFilterConfig(enabled = true, fileExtensions = listOf(".kt", ".kts")),
        issueResolvingFilter = IssueResolvingCommitFilterConfig(enabled = true),
        fullyResolvesIssueFilter = FullyResolvesIssueCommitFilterConfig(enabled = false),
        testUpdatedAPIsFilter = TestUpdatedAPIsCommitFilterConfig(enabled = true),
        hasSingleParentFilter = HasSingleParentFilterConfig(enabled = true),
    ),
    prSearch = PRSearchConfig.Search(
        complexityFilter = ComplexityFilterConfig(enabled = true, maxFiles = 30),
        hasCodeFileFilter = HasCodeFileFilterConfig(enabled = true, fileExtensions = listOf(".kt", ".kts")),
        hasTestFileFilter = HasTestFileFilterConfig(enabled = true, fileExtensions = listOf(".kt", ".kts")),
        issueResolvingFilter = IssueResolvingFilterConfig(enabled = true),
        fullyResolvesIssueFilter = FullyResolvesIssueFilterConfig(enabled = false),
        testUpdatedAPIsFilter = TestUpdatedAPIsFilterConfig(enabled = true),
    ),
    repoSearch = RepoSearchConfig.Search(
        languageFilter = LanguageFilterConfig(enabled = true, language = "Kotlin"),
        englishLanguageFilter = EnglishLanguageFilterConfig(enabled = true),
        starCountFilter = StarCountFilterConfig(enabled = true, minStars = 100),
        isArchivedFilter = IsArchivedFilterConfig(enabled = true),
        containsFileFilter = ContainsFileFilterConfig(
            enabled = true,
            containsAllFiles = listOf("build.gradle.kts"),
            containsAtLeastOneFiles = emptyList()
        ),
        hasDependencyFilter = HasDependencyFilterConfig(
            enabled = false,
            hasAllDependencies = listOf("org.springframework.boot:spring-boot")
        ),
        hasParentDependencyFilter = HasParentDependencyFilterConfig(enabled = false),
        testFileCountFilter = TestFileCountFilterConfig(enabled = true, minTestFiles = 1),
        hasRecentCommitFilter = HasRecentCommitFilterConfig(enabled = true),
        hasRecentIssueResolvingMergedPRFilterConfig = HasRecentIssueResolvingMergedPRFilterConfig(enabled = true),
        productionCodeFilter = ProductionCodeFilterConfig(enabled = true),
        topicFilter = TopicFilterConfig(enabled = false, topic = "security"),
        isInternalFilter = IsInternalFilterConfig(enabled = false),
        fileContentMatchesFilter = FileContentMatchesFilterConfig(enabled = false),
    ),
    ownerEmail = SHARED_OWNER_EMAIL,
    taskGeneration = TaskGenerationConfig(fetchVersion = false),
    executionValidation = ExecutionValidationConfig(
        cloneMethod = CloneMethod.HTTP,
        imageSaver = ImageSavingConfig(
            method = ImageSavingMethod.NONE,
            registryConfig = DockerRegistryConfig(
                registry = "test.registry.com",
                repository = "test.registry.com/repo",
                credentials = DockerRegistryCredentialType.GAR
            ),
            tag = "latest"
        ),
        maxRepairAttempts = 3,
    ),
    docker = DockerConfig(
        image = DockerImageConfig(
            dockerfileDirectory = "docker/jvm/",
            dockerImageTag = "benchmark-agent-env-jvm",
            agentExplanation = "The docker container already has Java, Kotlin, Gradle and Maven installed.\nBesides that SDKMAN is installed and you can use it to install any required SDKs or switch between SDKs.\nYou can check the installed versions using `ls ~/.sdkman/candidates/java`",
            buildPlatform = null,
        ),
        mounts = listOf(
            MountConfig(
                machinePath = "build/exec-validation/.gradle/wrapper/dists",
                containerPath = "/root/.gradle/wrapper/dists",
                createIfNotExists = true
            ),
            MountConfig(
                machinePath = "build/exec-validation/.gradle/caches",
                containerPath = "/root/.gradle/caches",
                createIfNotExists = true
            ),
            MountConfig(
                machinePath = "build/exec-validation/.m2/repository",
                containerPath = "/root/.m2/repository",
                createIfNotExists = true
            ),
        ),
        postCloneScript = null,
        isDockerInDocker = false,
    ),
    createdAt = Instant.DISTANT_PAST,
    updatedAt = Instant.DISTANT_PAST,
)

/** Tests set presets up straight from a request, splitting it the same way the service does. */
suspend fun ConfigRepository.createPresetFromRequest(request: SavePresetRequest, ownerId: String, ownerEmail: String): Preset =
    createPreset(request.name, request.description, request.toPresetSections(), ownerId, ownerEmail)

suspend fun ConfigRepository.updatePresetFromRequest(configId: String, request: SavePresetRequest, scope: OwnerScope): Preset? =
    updatePreset(configId, request.name, request.description, request.toPresetSections(), scope)

suspend fun OrchestratorService.createPresetFromRequest(user: CallerIdentity.User, request: SavePresetRequest): ServiceResult<Preset> =
    createPreset(user, request.name, request.description, request.toPresetSections())

suspend fun OrchestratorService.updatePresetFromRequest(id: String, request: SavePresetRequest, scope: OwnerScope): ServiceResult<Preset> =
    updatePreset(id, request.name, request.description, request.toPresetSections(), scope)

suspend fun OrchestratorService.uploadTaskInstancesFromRequest(request: UploadTaskInstancesRequest, scope: OwnerScope): ServiceResult<Int> =
    uploadTaskInstances(request.collectionId, request.items, scope, request.searchRunId)

fun testSavePresetRequest(
    name: String = "test-preset",
    description: String? = null,
    imageSavingMethod: ImageSavingMethod = DefaultConfig.executionValidation.imageSaver.method,
) = SavePresetRequest(
    name = name,
    description = description,
    main = DefaultConfig.main,
    commitSearch = DefaultConfig.commitSearch as CommitSearchConfig.Search,
    prSearch = DefaultConfig.prSearch as PRSearchConfig.Search,
    repoSearch = DefaultConfig.repoSearch as RepoSearchConfig.Search,
    taskGeneration = DefaultConfig.taskGeneration,
    executionValidation = DefaultConfig.executionValidation.let { it.copy(imageSaver = it.imageSaver.copy(method = imageSavingMethod)) },
    docker = DefaultConfig.docker,
)

fun testSearchPresetSections(
    vcs: VcsId = DefaultConfig.main.vcs,
    issueSystem: IssueSystemId = DefaultConfig.main.issueSystem.provider,
    issueSystemUrl: String? = if (issueSystem == IssueSystemId.YOUTRACK) "https://youtrack.example.invalid" else null,
) = SearchPresetSections(
    main = DefaultConfig.main.copy(vcs = vcs, issueSystem = IssueSystem(issueSystem, issueSystemUrl)),
    commitSearch = DefaultConfig.commitSearch as CommitSearchConfig.Search,
    prSearch = DefaultConfig.prSearch as PRSearchConfig.Search,
    repoSearch = DefaultConfig.repoSearch as RepoSearchConfig.Search,
    taskGeneration = DefaultConfig.taskGeneration,
)

fun testValidationPresetSections() = ValidationPresetSections(
    main = DefaultConfig.main,
    executionValidation = DefaultConfig.executionValidation,
    docker = DefaultConfig.docker,
)

fun testAcceptedOutcome(
    taskInstanceId: String,
    validationStrategy: ValidationStrategy = ValidationStrategy.SWE_BENCH,
    failToPass: List<TestSuite> = listOf(TestSuite("FailingTest", executionCommand = "mvn test -Dtest=FailingTest")),
    passToPass: List<TestSuite> = emptyList(),
    environment: Environment = Environment(dockerFileContent = "FROM ubuntu:22.04"),
) = ExecutionValidationMemoryStatus.Accepted(
    taskInstanceId = taskInstanceId,
    validationStrategy = validationStrategy,
    tests = SWETask.Tests(failToPass = failToPass, passToPass = passToPass),
    environment = environment,
)

/** An execution validation report in the shape the pipeline writes it, with the tests of [testAcceptedOutcome] by default. */
fun testExecutionReport(
    tests: SWETask.Tests = testAcceptedOutcome("any").tests,
    isDockerInDocker: Boolean = false,
): JsonElement {
    val json = Json { encodeDefaults = true }
    return buildJsonObject {
        put("failToPass", json.encodeToJsonElement(tests.failToPass))
        put("passToPass", json.encodeToJsonElement(tests.passToPass))
        put("actions", buildJsonArray { add(buildJsonObject { put("type", "StartDockerDaemon") }) })
        put("baseImage", buildJsonObject {
            put("tag", "base:latest")
            put("dockerfileContent", "FROM ubuntu:22.04")
            put("isDockerInDocker", isDockerInDocker)
        })
        put("setupCommands", buildJsonObject { put("build", buildJsonArray { add("mvn compile") }) })
    }
}

/** Shares [accepted] for reuse directly, as recording an accepted outcome would, with the validation's [report]. */
fun shareAcceptance(accepted: ExecutionValidationMemoryStatus.Accepted, report: JsonElement? = null) {
    transaction { upsertValidatedTask(accepted, report, Clock.System.now()) }
}

/**
 * Puts the collection's task in [status] directly, for tests whose subject is what the task looks like, not how it
 * got there. Stamps `updated_at` as a real write does, since "last touched" orders by it.
 */
fun arrangeTaskStatus(collectionId: String, taskInstanceId: String, status: TaskStatus, attempt: Int? = null) {
    transaction {
        TaskInstancesTable.update({
            (TaskInstancesTable.collectionId eq collectionId) and (TaskInstancesTable.taskInstanceId eq taskInstanceId)
        }) {
            it[TaskInstancesTable.status] = status.name
            if (attempt != null) it[TaskInstancesTable.attempt] = attempt
            it[TaskInstancesTable.updatedAt] = Clock.System.now()
        }
    }
}

/** Puts the collection's [taskInstanceId] in [batchId], whatever its status, as a validation run's batching does. */
fun putInBatch(collectionId: String, taskInstanceId: String, batchId: String) = transaction {
    TaskInstancesTable.update({ (TaskInstancesTable.collectionId eq collectionId) and (TaskInstancesTable.taskInstanceId eq taskInstanceId) }) {
        it[TaskInstancesTable.batchId] = batchId
    }
}

/** A neutral image configuration for persistence tests whose image already contains the repository. */
fun repositoryInImageDockerConfig() = DockerConfig(
    image = DockerImageConfig(
        dockerfileDirectory = "docker/example/",
        dockerImageTag = "benchmark-agent-env",
        agentExplanation = "Run the project's configured test command.",
        buildPlatform = null,
    ),
    mounts = listOf(
        MountConfig(
            machinePath = "example-validation-cache",
            containerPath = "/home/agent/.cache",
            createIfNotExists = false,
            type = MountType.VOLUME,
        ),
    ),
    postCloneScript = null,
    isDockerInDocker = false,
    repositoryInImage = true,
    envPassthrough = listOf("EXAMPLE_CLIENT_ID", "EXAMPLE_CLIENT_SECRET"),
    skipContainerValidation = true,
    bazelTestlogs = null,
    gitCredentials = listOf(
        GitCredentialConfig(
            host = "git.example.invalid",
            usernameEnv = "EXAMPLE_CLIENT_ID",
            passwordEnv = "EXAMPLE_CLIENT_SECRET",
        ),
    ),
)

/** A generic housekeeping fixture whose volume target matches [repositoryInImageDockerConfig]. */
fun testCacheHousekeepingConfig() = DefaultConfig.executionValidation.copy(
    cacheHousekeeping = CacheHousekeepingConfig(
        enabled = true,
        reserveGb = 5.0,
        helperImage = "ubuntu:22.04",
        targets = listOf(
            CacheTargetConfig(
                name = "build-cache",
                volume = "example-validation-cache",
                subdir = "build-cache",
                maxGb = 5.0,
                cleanup = "docker/cleanup/docker-build-cache.sh",
            ),
        ),
    ),
)
