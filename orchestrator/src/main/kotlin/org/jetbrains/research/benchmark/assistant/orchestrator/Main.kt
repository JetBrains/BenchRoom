package org.jetbrains.research.benchmark.assistant.orchestrator

import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.Dispatchers
import org.jetbrains.research.benchmark.assistant.orchestrator.api.DatabaseHealthChecker
import org.jetbrains.research.benchmark.assistant.orchestrator.api.configureBuildControlEndpoints
import org.jetbrains.research.benchmark.assistant.orchestrator.api.configureEndpoints
import org.jetbrains.research.benchmark.assistant.orchestrator.api.configurePlugins
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.BasicAuthCredentials
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.GoogleTokenVerifier
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.TEAMCITY_WEBHOOK_SERVICE
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.configureAuth
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.toCallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.*
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.DatabaseFactory
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.RunEnvParameters
import org.jetbrains.research.benchmark.assistant.orchestrator.service.BuildControlService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.BuildStateTracker
import org.jetbrains.research.benchmark.assistant.orchestrator.service.HttpRunTokenVerifier
import org.jetbrains.research.benchmark.assistant.orchestrator.service.RunTokenVerifier
import org.jetbrains.research.benchmark.assistant.orchestrator.service.OrchestratorService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.PipelineRunService
import org.jetbrains.research.benchmark.assistant.orchestrator.service.SharedPoolVisibilityPolicy
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.NoopTeamCityClient
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.TeamCityClient
import org.jetbrains.research.benchmark.assistant.orchestrator.teamcity.TeamCityHttpClient
import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger("org.jetbrains.research.benchmark.assistant.orchestrator.Main")

suspend fun main() {
    val config = OrchestratorConfig.fromEnvironment()
    logger.info("Starting orchestrator with config: port=${config.serverPort}, db=${config.dbUrl}")

    DatabaseFactory.init(config.dbUrl, config.dbUser, config.dbPassword)

    val ioDispatcher = Dispatchers.IO
    val runRepo = PipelineRunRepository(ioDispatcher)
    val batchRepo = ValidationBatchRepository(ioDispatcher)
    val buildRepo = BuildRepository(ioDispatcher)
    val collectionRepo = CollectionRepository(ioDispatcher)
    val configRepo = ConfigRepository(ioDispatcher)
    val taskRepo = TaskInstanceRepository(ioDispatcher)
    val executionValidationMemoryRepo = ExecutionValidationMemoryRepository(ioDispatcher)
    val userRepo = UserRepository(ioDispatcher)
    // Provision the shared-pool owner eagerly so the policy never races the first request.
    val policy = SharedPoolVisibilityPolicy(userRepo, sharedOwnerEmail = config.devUserEmail)
    userRepo.findOrCreate(config.devUserEmail)
    val teamCityServiceCredentials = config.basicAuthCredentials
        .filterIsInstance<BasicAuthCredentials.ServiceCredentials>()
        .find { it.serviceName == "teamcity" }

    val teamCityClient: TeamCityClient = config.teamCityConfig?.let { teamCityConfig ->
        TeamCityHttpClient(
            baseUrl = teamCityConfig.url,
            authToken = teamCityConfig.token,
            orchestratorBaseUrl = config.orchestratorBaseUrl,
            serviceCredentials = teamCityServiceCredentials,
            buildBranch = teamCityConfig.buildBranch,
            buildConfigId = teamCityConfig.buildConfigId,
        )
    } ?: run {
        logger.info("TEAMCITY_ENABLED=false; using NoopTeamCityClient. Run pipeline workers locally with the returned run/batch ids.")
        NoopTeamCityClient(
            orchestratorBaseUrl = config.orchestratorBaseUrl,
            serviceCredentials = teamCityServiceCredentials,
        )
    }

    // Optional environment defaults for run credentials. Request values override these defaults.
    if (!config.defaultGithubToken.isBlank() && !config.defaultLitellmToken.isBlank()) {
        logger.info("Default user credentials found in environment; requests may omit credentials (local mode)")
    }
    val defaultEnvParameters = RunEnvParameters(
        githubToken = config.defaultGithubToken,
        litellmToken = config.defaultLitellmToken,
        litellmBaseUrl = config.defaultLitellmBaseUrl ?: "",
        youtrackToken = config.defaultYoutrackToken,
    )

    // Create API-facing service (used by Routes)
    val pipelineRunService = PipelineRunService(
        runRepo = runRepo,
        buildRepo = buildRepo,
        taskRepo = taskRepo,
        teamCityBaseUrl = config.teamCityConfig?.url,
    )

    val buildStateTracker = BuildStateTracker(buildRepo, taskRepo)

    // Create worker-facing orchestrator (polls TC and advances run stages)
    val orchestratorService = OrchestratorService(
        runRepo = runRepo,
        batchRepo = batchRepo,
        buildRepo = buildRepo,
        collectionRepo = collectionRepo,
        configRepo = configRepo,
        taskInstanceRepo = taskRepo,
        executionValidationMemoryRepo = executionValidationMemoryRepo,
        teamCityClient = teamCityClient,
        defaultEnvParameters = defaultEnvParameters,
        smokeModeEnabled = config.smokeModeEnabled,
        buildStateTracker = buildStateTracker,
        tokenVerifier = if (config.tokenCheckEnabled) HttpRunTokenVerifier() else RunTokenVerifier.ACCEPT_ALL,
    )

    val buildControlService = BuildControlService(
        buildRepo = buildRepo,
        runRepo = runRepo,
        collectionRepo = collectionRepo,
        taskRepo = taskRepo,
        teamCityClient = teamCityClient,
        orchestratorService = orchestratorService,
        buildStateTracker = buildStateTracker,
    )
    if (config.basicAuthCredentials.none { it is BasicAuthCredentials.ServiceCredentials && it.serviceName == TEAMCITY_WEBHOOK_SERVICE }) {
        logger.info("No teamcity-webhook login configured; TeamCity webhooks will be rejected")
    }

    val healthChecker = DatabaseHealthChecker(ioDispatcher)

    // Start Ktor HTTP server
    embeddedServer(Netty, port = config.serverPort) {
        configurePlugins()
        configureAuth(
            enabled = config.authEnabled,
            devUserEmail = config.devUserEmail,
            verifier = GoogleTokenVerifier(),
            basicAuthCredentials = config.basicAuthCredentials,
            resolveUser = { email -> userRepo.findOrCreate(email).toCallerIdentity() },
            resolveScope = { caller -> policy.scopeFor(caller) },
        )
        configureEndpoints(pipelineRunService, orchestratorService, healthChecker)
        configureBuildControlEndpoints(buildControlService)
    }.start(wait = true)
}
