package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository

import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.*
import org.jetbrains.research.benchmark.assistant.orchestrator.model.domain.config.Preset
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.to
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.SearchFilterSerializer
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.ownedWithin
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.runOwnedWithin
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table.*

class ConfigRepository(dispatcher: CoroutineDispatcher) : DatabaseRepository(dispatcher) {

    companion object {
        /**
         * Where an orchestrated run puts its dataset. A run started through the orchestrator writes
         * its tasks to the orchestrator itself (RemoteStageStorage), so nothing reads this back — the
         * pipeline only creates the directory. It is deliberately format-agnostic: a Harbor (or any
         * other) dataset is built from the collected results afterwards, on request.
         */
        const val RUN_DATASET_PATH = "dataset"
    }

    /** Presets always carry every section, so requiring all of them here is safe. */
    private val fullConfigJoin =
        ConfigsTable
            .innerJoin(MainConfigsTable)
            .innerJoin(DockerConfigsTable)
            .innerJoin(ExecutionValidationConfigsTable)
            .innerJoin(TaskGenerationConfigsTable)
            .join(UsersTable, JoinType.INNER, ConfigsTable.ownerId, UsersTable.id)

    /** Reads a config of either kind: a run config only has the sections its run type needed. */
    private val sectionsJoin =
        ConfigsTable
            .innerJoin(MainConfigsTable)
            .join(DockerConfigsTable, JoinType.LEFT, ConfigsTable.id, DockerConfigsTable.configId)
            .join(ExecutionValidationConfigsTable, JoinType.LEFT, ConfigsTable.id, ExecutionValidationConfigsTable.configId)
            .join(TaskGenerationConfigsTable, JoinType.LEFT, ConfigsTable.id, TaskGenerationConfigsTable.configId)

    /** Returns every preset within [scope]; per-run/per-collection snapshots are excluded. */
    suspend fun findAllPresets(scope: OwnerScope): List<Preset> = dbQuery {
        fullConfigJoin
            .selectAll()
            .where { (ConfigsTable.isPreset eq true) and ownedWithin(ConfigsTable.ownerId, scope) }
            .map { toPreset(it) }
    }

    /** Resolves a preset by id within [scope]. Run configs are not presets and never match. */
    suspend fun findPresetById(id: String, scope: OwnerScope): Preset? = dbQuery {
        fullConfigJoin
            .selectAll()
            .where {
                (ConfigsTable.id eq id) and
                (ConfigsTable.isPreset eq true) and
                ownedWithin(ConfigsTable.ownerId, scope)
            }
            .singleOrNull()
            ?.let { toPreset(it) }
    }

    /**
     * Resolves a preset by name within [scope]; snapshots share their source's name and are
     * never matched here. Names are unique per owner, so a user scope (own + shared) may match
     * two presets — the caller's own wins (Owners lists the caller first).
     *
     * TODO(teams): once teammates' presets become visible, two teammates may both own a preset
     *  with this name and no precedence rule can break that tie. Run-starting must then select
     *  presets by id (presetName stays as provenance only) or return a list here.
     */
    suspend fun findPresetByName(name: String, scope: OwnerScope): Preset? = dbQuery {
        val matches = fullConfigJoin
            .selectAll()
            .where {
                (ConfigsTable.name eq name) and
                (ConfigsTable.isPreset eq true) and
                ownedWithin(ConfigsTable.ownerId, scope)
            }
            .map { it }
        val preferred = when (scope) {
            is OwnerScope.Owners -> matches.firstOrNull { it[ConfigsTable.ownerId] == scope.ownerIds.first() }
            OwnerScope.All -> null
        }
        (preferred ?: matches.firstOrNull())?.let { toPreset(it) }
    }

    /**
     * The typed [RunConfig] a running pipeline consumes: the sections the run was started with,
     * accompanied by the parameters recorded on the pipeline run.
     *
     * The variant matches the run's [RunType], and a run stores exactly the sections its type
     * needs. Returns null when the run does not exist, or when its config is missing
     * a section its type requires.
     */
    suspend fun findByPipelineRunId(runId: String, scope: OwnerScope): RunConfig? = dbQuery {
        // Left joins: a run config only holds the sections its run type needs.
        val row = PipelineRunsTable
            .join(ConfigsTable, JoinType.INNER, PipelineRunsTable.configId, ConfigsTable.id)
            .innerJoin(MainConfigsTable)
            .join(DockerConfigsTable, JoinType.LEFT, ConfigsTable.id, DockerConfigsTable.configId)
            .join(ExecutionValidationConfigsTable, JoinType.LEFT, ConfigsTable.id, ExecutionValidationConfigsTable.configId)
            .join(TaskGenerationConfigsTable, JoinType.LEFT, ConfigsTable.id, TaskGenerationConfigsTable.configId)
            .selectAll()
            .where {
                (PipelineRunsTable.id eq runId) and
                runOwnedWithin(scope)
            }
            .singleOrNull()
            ?: return@dbQuery null

        val params = readRunParameters(row)
        val configId = row[ConfigsTable.id]
        when (RunType.valueOf(row[PipelineRunsTable.runType])) {
            RunType.SEARCH -> {
                row.withSection(TaskGenerationConfigsTable.configId) ?: return@dbQuery null
                val filters = readFilters(configId)
                SearchRunConfig(
                    id = configId,
                    name = row[ConfigsTable.name],
                    description = row[ConfigsTable.description],
                    main = readMainConfig(row),
                    params = params,
                    commitSearch = readCommitSearch(params.specificCommitHashes, filters),
                    prSearch = readPRSearch(params.specificPrNumbers, filters),
                    repoSearch = readRepoSearch(params.specificRepoIdentifiers, filters),
                    taskGeneration = readTaskGenerationConfig(row),
                    createdAt = row[ConfigsTable.createdAt],
                    updatedAt = row[ConfigsTable.updatedAt],
                )
            }
            RunType.VALIDATION -> {
                row.withSection(ExecutionValidationConfigsTable.configId) ?: return@dbQuery null
                row.withSection(DockerConfigsTable.configId) ?: return@dbQuery null
                ValidationRunConfig(
                    id = configId,
                    name = row[ConfigsTable.name],
                    description = row[ConfigsTable.description],
                    main = readMainConfig(row),
                    params = params,
                    executionValidation = readExecutionValidationConfig(row),
                    docker = readDockerConfig(row, readMounts(configId)),
                    createdAt = row[ConfigsTable.createdAt],
                    updatedAt = row[ConfigsTable.updatedAt],
                )
            }
            RunType.SEARCH_VALIDATE -> {
                row.withSection(TaskGenerationConfigsTable.configId) ?: return@dbQuery null
                row.withSection(ExecutionValidationConfigsTable.configId) ?: return@dbQuery null
                row.withSection(DockerConfigsTable.configId) ?: return@dbQuery null
                val filters = readFilters(configId)
                SearchValidateRunConfig(
                    id = configId,
                    name = row[ConfigsTable.name],
                    description = row[ConfigsTable.description],
                    main = readMainConfig(row),
                    params = params,
                    commitSearch = readCommitSearch(params.specificCommitHashes, filters),
                    prSearch = readPRSearch(params.specificPrNumbers, filters),
                    repoSearch = readRepoSearch(params.specificRepoIdentifiers, filters),
                    taskGeneration = readTaskGenerationConfig(row),
                    executionValidation = readExecutionValidationConfig(row),
                    docker = readDockerConfig(row, readMounts(configId)),
                    createdAt = row[ConfigsTable.createdAt],
                    updatedAt = row[ConfigsTable.updatedAt],
                )
            }
        }
    }

    /** The main section of the config a run was started with, or null when the run does not exist. */
    suspend fun findMainConfigByPipelineRunId(runId: String, scope: OwnerScope): MainConfig? = dbQuery {
        PipelineRunsTable
            .join(ConfigsTable, JoinType.INNER, PipelineRunsTable.configId, ConfigsTable.id)
            .innerJoin(MainConfigsTable)
            .selectAll()
            .where {
                (PipelineRunsTable.id eq runId) and
                runOwnedWithin(scope)
            }
            .singleOrNull()
            ?.let(::readMainConfig)
    }

    /** The agent profile of the config a run was started with, or null when the run does not exist or does not validate. */
    suspend fun findAgentProfileByPipelineRunId(runId: String, scope: OwnerScope): AgentProfile? = dbQuery {
        PipelineRunsTable
            .join(ExecutionValidationConfigsTable, JoinType.INNER, PipelineRunsTable.configId, ExecutionValidationConfigsTable.configId)
            .selectAll()
            .where {
                (PipelineRunsTable.id eq runId) and
                ownedWithin(PipelineRunsTable.ownerId, scope)
            }
            .singleOrNull()
            ?.let { AgentProfile.valueOf(it[ExecutionValidationConfigsTable.agentProfile]) }
    }

    /** This row if it carries the section [sectionConfigId] belongs to, or null if the left join found none. */
    private fun ResultRow.withSection(sectionConfigId: Column<String>): ResultRow? =
        takeIf { getOrNull(sectionConfigId) != null }

    suspend fun createPreset(name: String, description: String?, sections: PresetSections, ownerId: String, ownerEmail: String): Preset {
        val id = UUID.randomUUID().toString()
        val now = Clock.System.now()
        dbQuery {
            insertConfig(id, name, description, now, isPreset = true, ownerId = ownerId)
            insertMainConfig(id, sections.main)
            insertFilters(id, sections.commitSearch, sections.prSearch, sections.repoSearch)
            insertDockerConfig(id, sections.docker)
            insertExecutionValidationConfig(id, sections.executionValidation)
            insertTaskGenerationConfig(id, sections.taskGeneration)
        }
        return Preset(
            id = id,
            name = name,
            description = description,
            main = sections.main,
            commitSearch = sections.commitSearch,
            prSearch = sections.prSearch,
            repoSearch = sections.repoSearch,
            taskGeneration = sections.taskGeneration,
            executionValidation = sections.executionValidation,
            docker = sections.docker,
            ownerEmail = ownerEmail,
            createdAt = now,
            updatedAt = now
        )
    }

    /**
     * Rewrites a preset in place. Snapshots are refused: the runs that consumed them must keep
     * reading the exact config they were launched with. Returns null when [configId] is not an
     * existing preset.
     */
    suspend fun updatePreset(configId: String, name: String, description: String?, sections: PresetSections, scope: OwnerScope): Preset? {
        val now = Clock.System.now()
        dbQuery {
            // The scope guard lives in the statement itself (like the task-instance updates),
            // so the mutation stays safe even if a future caller forgets the service-layer check.
            val existing = ConfigsTable
                .selectAll()
                .where { (ConfigsTable.id eq configId) and ownedWithin(ConfigsTable.ownerId, scope) }
                .singleOrNull()
                ?: return@dbQuery null
            if (!existing[ConfigsTable.isPreset]) return@dbQuery null
            ConfigsTable.update({ ConfigsTable.id eq configId }) {
                it[ConfigsTable.name] = name
                it[ConfigsTable.description] = description
                it[updatedAt] = now
            }
            deleteConfigSections(configId)
            insertMainConfig(configId, sections.main)
            insertFilters(configId, sections.commitSearch, sections.prSearch, sections.repoSearch)
            insertDockerConfig(configId, sections.docker)
            insertExecutionValidationConfig(configId, sections.executionValidation)
            insertTaskGenerationConfig(configId, sections.taskGeneration)
            existing[ConfigsTable.createdAt]
        } ?: return null
        // Re-read through the join so the returned preset carries the (unchanged) owner email.
        return findPresetById(configId, OwnerScope.All)
    }

    /** True when [configId] is a reusable preset, false when it is a run snapshot, null when unknown. */
    suspend fun isPreset(configId: String): Boolean? = dbQuery { readIsPreset(configId) }

    /**
     * Hard-deletes the preset and all its section rows. Presets carry no permanent referrers
     * (runs and collections point at their own snapshots), so this is always safe for a preset.
     * Snapshots are refused: runs and collections reference them and must stay resolvable.
     * Returns false when the config doesn't exist or is a snapshot.
     */
    suspend fun deletePreset(configId: String, scope: OwnerScope): Boolean = dbQuery {
        if (readIsPreset(configId) != true) return@dbQuery false
        val deletable = ConfigsTable.selectAll()
            .where { (ConfigsTable.id eq configId) and ownedWithin(ConfigsTable.ownerId, scope) }
            .any()
        if (!deletable) return@dbQuery false
        deleteConfigSections(configId)
        ConfigsTable.deleteWhere { ConfigsTable.id eq configId } > 0
    }

    /**
     * Hard-deletes a run's config snapshot together with its section rows, for a run that is being
     * discarded before it ever started. Presets are refused; returns false for them and unknown ids.
     */
    suspend fun deleteRunConfig(configId: String, scope: OwnerScope): Boolean = dbQuery {
        if (readIsPreset(configId) != false) return@dbQuery false
        val deletable = ConfigsTable.selectAll()
            .where { (ConfigsTable.id eq configId) and ownedWithin(ConfigsTable.ownerId, scope) }
            .any()
        if (!deletable) return@dbQuery false
        deleteConfigSections(configId)
        ConfigsTable.deleteWhere { ConfigsTable.id eq configId } > 0
    }

    /**
     * Stores the sections a run was started with as that run's own config (`is_preset = false`) and
     * returns its id. [name] is the preset those sections came from, which is how a run reports what
     * it is running. The [sections] variant determines which section rows exist — a search run's
     * config carries no validation sections and vice versa, by construction.
     */
    suspend fun createRunConfig(sections: RunPresetSections, name: String, ownerId: String): String = dbQuery {
        val id = UUID.randomUUID().toString()
        val now = Clock.System.now()
        insertConfig(id, name = name, description = null, now = now, isPreset = false, ownerId = ownerId)
        insertMainConfig(id, sections.main)
        when (sections) {
            is SearchPresetSections -> {
                insertFilters(id, sections.commitSearch, sections.prSearch, sections.repoSearch)
                insertTaskGenerationConfig(id, sections.taskGeneration)
            }

            is ValidationPresetSections -> {
                insertDockerConfig(id, sections.docker)
                insertExecutionValidationConfig(id, sections.executionValidation)
            }
        }
        id
    }

    /**
     * Copies an existing config — a preset, or an earlier run's config — into a new run config and
     * returns its id, or null when the source doesn't exist. Only the sections the source actually
     * has are copied, so copying a search run's config yields another search-only config.
     *
     * The source's name comes along, which is what records the preset the run was started from.
     */
    suspend fun copyIntoRunConfig(sourceConfigId: String, ownerId: String): String? = dbQuery {
        val row = sectionsJoin
            .selectAll()
            .where { ConfigsTable.id eq sourceConfigId }
            .singleOrNull()
            ?: return@dbQuery null
        val filters = readFilters(sourceConfigId)
        val mounts = readMounts(sourceConfigId)
        val id = UUID.randomUUID().toString()
        val now = Clock.System.now()
        // An exact copy of the sections, carrying the source's name unqualified, but owned by
        // the run's creator, not the source preset's owner.
        insertConfig(id, row[ConfigsTable.name], row[ConfigsTable.description], now, isPreset = false, ownerId = ownerId)
        insertMainConfig(id, readMainConfig(row))
        if (row.getOrNull(TaskGenerationConfigsTable.configId) != null) {
            insertFilters(
                id,
                readCommitSearch(specificCommitHashes = null, filters = filters) as CommitSearchConfig.Search,
                readPRSearch(specificPrNumbers = null, filters = filters) as PRSearchConfig.Search,
                readRepoSearch(specificRepoIdentifiers = null, filters = filters) as RepoSearchConfig.Search,
            )
            insertTaskGenerationConfig(id, readTaskGenerationConfig(row))
        }
        if (row.getOrNull(DockerConfigsTable.configId) != null) {
            insertDockerConfig(id, readDockerConfig(row, mounts))
        }
        if (row.getOrNull(ExecutionValidationConfigsTable.configId) != null) {
            insertExecutionValidationConfig(id, readExecutionValidationConfig(row))
        }
        id
    }

    private fun readIsPreset(configId: String): Boolean? = ConfigsTable
        .selectAll()
        .where { ConfigsTable.id eq configId }
        .singleOrNull()
        ?.get(ConfigsTable.isPreset)

    private fun deleteConfigSections(targetConfigId: String) {
        MainConfigsTable.deleteWhere { MainConfigsTable.configId eq targetConfigId }
        ConfigFiltersTable.deleteWhere { ConfigFiltersTable.configId eq targetConfigId }
        DockerMountsTable.deleteWhere { DockerMountsTable.configId eq targetConfigId }
        DockerEnvPassthroughTable.deleteWhere { DockerEnvPassthroughTable.configId eq targetConfigId }
        DockerGitCredentialsTable.deleteWhere { DockerGitCredentialsTable.configId eq targetConfigId }
        DockerConfigsTable.deleteWhere { DockerConfigsTable.configId eq targetConfigId }
        ExecutionValidationConfigsTable.deleteWhere { ExecutionValidationConfigsTable.configId eq targetConfigId }
        TaskGenerationConfigsTable.deleteWhere { TaskGenerationConfigsTable.configId eq targetConfigId }
    }


    private fun insertConfig(
        id: String,
        name: String,
        description: String?,
        now: Instant,
        isPreset: Boolean,
        ownerId: String,
    ) {
        ConfigsTable.insert {
            it[ConfigsTable.id] = id
            it[ConfigsTable.name] = name
            it[ConfigsTable.description] = description
            it[ConfigsTable.ownerId] = ownerId
            it[createdAt] = now
            it[updatedAt] = now
            it[ConfigsTable.isPreset] = isPreset
        }
    }

    private fun insertMainConfig(id: String, main: MainConfig) {
        MainConfigsTable.insert {
            it[configId] = id
            it[vcs] = main.vcs.toString()
            it[issueSystem] = main.issueSystem.provider.toString()
            it[jiraUrl] = main.issueSystem.jiraUrl
            it[codeChangeType] = main.codeChangeType.toString()
            it[codeChangeCutoffMonths] = main.codeChangeCutoffMonths
        }
    }

    private fun insertFilters(
        id: String,
        commitSearch: CommitSearchConfig.Search,
        prSearch: PRSearchConfig.Search,
        repoSearch: RepoSearchConfig.Search,
    ) {
        val allFilters = SearchFilterSerializer.toNamedFilters(commitSearch, "commit_search") +
            SearchFilterSerializer.toNamedFilters(prSearch, "pr_search") +
            SearchFilterSerializer.toNamedFilters(repoSearch, "repo_search")

        for ((filterName, parameters) in allFilters) {
            ConfigFiltersTable.insert {
                it[ConfigFiltersTable.id] = UUID.randomUUID().toString()
                it[configId] = id
                it[ConfigFiltersTable.filterName] = filterName
                it[parametersJson] = parameters
            }
        }
    }

    private fun insertDockerConfig(id: String, docker: DockerConfig) {
        DockerConfigsTable.insert {
            it[configId] = id
            it[dockerfileDirectory] = docker.image.dockerfileDirectory
            it[dockerImageTag] = docker.image.dockerImageTag
            it[agentExplanation] = docker.image.agentExplanation
            it[buildPlatform] = docker.image.buildPlatform
            it[postCloneScript] = docker.postCloneScript
            it[isDockerInDocker] = docker.isDockerInDocker
            it[repositoryInImage] = docker.repositoryInImage
            it[skipContainerValidation] = docker.skipContainerValidation
            it[bazelTestlogs] = docker.bazelTestlogs
        }

        for (mount in docker.mounts) {
            DockerMountsTable.insert {
                it[configId] = id
                it[machinePath] = mount.machinePath
                it[containerPath] = mount.containerPath
                it[createIfNotExists] = mount.createIfNotExists
                it[mountType] = mount.type.name
            }
        }

        for (variable in docker.envPassthrough.distinct()) {
            DockerEnvPassthroughTable.insert {
                it[configId] = id
                it[name] = variable
            }
        }

        for (credential in docker.gitCredentials) {
            DockerGitCredentialsTable.insert {
                it[configId] = id
                it[host] = credential.host
                it[usernameEnv] = credential.usernameEnv
                it[passwordEnv] = credential.passwordEnv
            }
        }
    }

    private fun insertExecutionValidationConfig(id: String, executionValidation: ExecutionValidationConfig) {
        ExecutionValidationConfigsTable.insert {
            it[configId] = id
            it[cloneMethod] = executionValidation.cloneMethod.toString()
            it[validationStrategy] = executionValidation.validationStrategy.toString()
            it[imageSavingMethod] = executionValidation.imageSaver.method.toString()
            it[registryAddress] = executionValidation.imageSaver.registryConfig.registry
            it[repositoryAddress] = executionValidation.imageSaver.registryConfig.repository
            it[credentials] = executionValidation.imageSaver.registryConfig.credentials.toString()
            it[imageTag] = executionValidation.imageSaver.tag
            it[maxRepairAttempts] = executionValidation.maxRepairAttempts
            it[cacheHousekeeping] = executionValidation.cacheHousekeeping
            it[agentProfile] = executionValidation.agentProfile.name
            it[executionTimeoutMinutes] = executionValidation.executionTimeoutMinutes
        }
    }

    private fun insertTaskGenerationConfig(id: String, taskGeneration: TaskGenerationConfig) {
        TaskGenerationConfigsTable.insert {
            it[configId] = id
            it[fetchVersion] = taskGeneration.fetchVersion
        }
    }


    private fun readRunParameters(row: ResultRow): RunParameters = RunParameters(
        datasetPath = RUN_DATASET_PATH,
        specificCommitHashes = row[PipelineRunsTable.specificCommitHashes].orEmpty(),
        specificPrNumbers = row[PipelineRunsTable.specificPrNumbers].orEmpty(),
        specificRepoIdentifiers = row[PipelineRunsTable.specificRepoIdentifiers].orEmpty(),
        maxTasksToFind = row[PipelineRunsTable.maxTasksToFind] ?: 0,
        // A null run-level cap means "no limit / validate all pending tasks"
        maxTasksToValidate = row[PipelineRunsTable.maxTasksToValidate] ?: Int.MAX_VALUE,
        reuseExistingTasks = row[PipelineRunsTable.reuseExistingTasks],
    )

    private fun toPreset(row: ResultRow): Preset {
        val id = row[ConfigsTable.id]
        val filters = readFilters(id)
        val mounts = readMounts(id)
        return Preset(
            id = id,
            name = row[ConfigsTable.name],
            description = row[ConfigsTable.description],
            main = readMainConfig(row),
            commitSearch = readCommitSearch(specificCommitHashes = null, filters = filters),
            prSearch = readPRSearch(specificPrNumbers = null, filters = filters),
            repoSearch = readRepoSearch(specificRepoIdentifiers = null, filters = filters),
            taskGeneration = readTaskGenerationConfig(row),
            executionValidation = readExecutionValidationConfig(row),
            docker = readDockerConfig(row, mounts),
            ownerEmail = row[UsersTable.email],
            createdAt = row[ConfigsTable.createdAt],
            updatedAt = row[ConfigsTable.updatedAt],
        )
    }

    private fun readMainConfig(row: ResultRow): MainConfig =
        MainConfig(
            vcs = VcsId.valueOf(row[MainConfigsTable.vcs]),
            issueSystem = IssueSystem(
                provider = IssueSystemId.valueOf(row[MainConfigsTable.issueSystem]),
                url = row[MainConfigsTable.jiraUrl],
            ),
            codeChangeType = CodeChangeType.valueOf(row[MainConfigsTable.codeChangeType]),
            codeChangeCutoffMonths = row[MainConfigsTable.codeChangeCutoffMonths],
        )

    private fun readExecutionValidationConfig(row: ResultRow): ExecutionValidationConfig =
        ExecutionValidationConfig(
            cloneMethod = CloneMethod.valueOf(row[ExecutionValidationConfigsTable.cloneMethod]),
            validationStrategy = ValidationStrategy.valueOf(row[ExecutionValidationConfigsTable.validationStrategy]),
            imageSaver = ImageSavingConfig(
                method = ImageSavingMethod.valueOf(row[ExecutionValidationConfigsTable.imageSavingMethod]),
                registryConfig = DockerRegistryConfig(
                    registry = row[ExecutionValidationConfigsTable.registryAddress] ?: "",
                    repository = row[ExecutionValidationConfigsTable.repositoryAddress] ?: "",
                    credentials = DockerRegistryCredentialType.valueOf(
                        row[ExecutionValidationConfigsTable.credentials] ?: ""
                    )
                ),
                tag = row[ExecutionValidationConfigsTable.imageTag] ?: "latest"
            ),
            maxRepairAttempts = row[ExecutionValidationConfigsTable.maxRepairAttempts],
            cacheHousekeeping = row[ExecutionValidationConfigsTable.cacheHousekeeping] ?: CacheHousekeepingConfig(),
            agentProfile = AgentProfile.valueOf(row[ExecutionValidationConfigsTable.agentProfile]),
            executionTimeoutMinutes = row[ExecutionValidationConfigsTable.executionTimeoutMinutes],
        )

    private fun readFilters(configId: String): Map<String, String?> =
        ConfigFiltersTable.selectAll().where { ConfigFiltersTable.configId eq configId }
            .associate { it[ConfigFiltersTable.filterName] to it[ConfigFiltersTable.parametersJson] }

    private fun readMounts(configId: String): List<MountConfig> =
        DockerMountsTable.selectAll().where { DockerMountsTable.configId eq configId }.map {
            MountConfig(
                machinePath = it[DockerMountsTable.machinePath],
                containerPath = it[DockerMountsTable.containerPath],
                createIfNotExists = it[DockerMountsTable.createIfNotExists],
                type = MountType.valueOf(it[DockerMountsTable.mountType]),
            )
        }

    private fun readEnvPassthrough(configId: String): List<String> =
        DockerEnvPassthroughTable.selectAll().where { DockerEnvPassthroughTable.configId eq configId }
            .orderBy(DockerEnvPassthroughTable.name)
            .map { it[DockerEnvPassthroughTable.name] }

    private fun readGitCredentials(configId: String): List<GitCredentialConfig> =
        DockerGitCredentialsTable.selectAll().where { DockerGitCredentialsTable.configId eq configId }
            .orderBy(DockerGitCredentialsTable.host)
            .map {
                GitCredentialConfig(
                    host = it[DockerGitCredentialsTable.host],
                    usernameEnv = it[DockerGitCredentialsTable.usernameEnv],
                    passwordEnv = it[DockerGitCredentialsTable.passwordEnv],
                )
            }

    private fun readTaskGenerationConfig(row: ResultRow): TaskGenerationConfig =
        TaskGenerationConfig(fetchVersion = row[TaskGenerationConfigsTable.fetchVersion])

    private fun readDockerConfig(row: ResultRow, mounts: List<MountConfig>): DockerConfig =
        DockerConfig(
            image = DockerImageConfig(
                dockerfileDirectory = row[DockerConfigsTable.dockerfileDirectory],
                dockerImageTag = row[DockerConfigsTable.dockerImageTag],
                agentExplanation = row[DockerConfigsTable.agentExplanation],
                buildPlatform = row[DockerConfigsTable.buildPlatform]
            ),
            mounts = mounts,
            postCloneScript = row[DockerConfigsTable.postCloneScript],
            isDockerInDocker = row[DockerConfigsTable.isDockerInDocker],
            repositoryInImage = row[DockerConfigsTable.repositoryInImage],
            envPassthrough = readEnvPassthrough(row[DockerConfigsTable.configId]),
            skipContainerValidation = row[DockerConfigsTable.skipContainerValidation],
            bazelTestlogs = row[DockerConfigsTable.bazelTestlogs],
            gitCredentials = readGitCredentials(row[DockerConfigsTable.configId]),
        )


    private fun readCommitSearch(specificCommitHashes: List<String>?, filters: Map<String, String?>): CommitSearchConfig {
        if (!specificCommitHashes.isNullOrEmpty()) {
            return CommitSearchConfig.SpecificCommits(commitHashes = specificCommitHashes)
        }
        return SearchFilterSerializer.fromNamedFilters<CommitSearchConfig.Search>("commit_search", filters)
    }

    private fun readPRSearch(specificPrNumbers: List<Int>?, filters: Map<String, String?>): PRSearchConfig {
        if (!specificPrNumbers.isNullOrEmpty()) {
            return PRSearchConfig.SpecificPRs(prNumbers = specificPrNumbers)
        }
        return SearchFilterSerializer.fromNamedFilters<PRSearchConfig.Search>("pr_search", filters)
    }

    private fun readRepoSearch(specificRepoIdentifiers: List<String>?, filters: Map<String, String?>): RepoSearchConfig {
        if (!specificRepoIdentifiers.isNullOrEmpty()) {
            val repositories = specificRepoIdentifiers.map { identifier ->
                val (owner, name) = identifier.split("/", limit = 2)
                RepositoryIdentifier(owner = owner, name = name)
            }
            return RepoSearchConfig.SpecificRepositories(repositories = repositories)
        }
        return SearchFilterSerializer.fromNamedFilters<RepoSearchConfig.Search>("repo_search", filters)
    }
}