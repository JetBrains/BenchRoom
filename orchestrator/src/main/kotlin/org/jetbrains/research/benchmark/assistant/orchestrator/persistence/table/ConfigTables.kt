package org.jetbrains.research.benchmark.assistant.orchestrator.persistence.table

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.datetime.timestamp
import org.jetbrains.research.benchmark.assistant.common.model.domain.config.*

object ConfigsTable : Table("configs") {
    val id = text("id")
    // A preset's own name; for a run config, the name of the preset its sections came from.
    val name = text("name")
    val description = text("description").nullable()
    val ownerId = text("owner_id")
        .references(UsersTable.id, ReferenceOption.NO_ACTION, ReferenceOption.NO_ACTION, "configs_owner_id_fkey")
        .index("configs_owner_idx")
    val createdAt = timestamp("created_at")
    val updatedAt = timestamp("updated_at")
    // Distinguishes reusable presets (managed through the UI) from the immutable per-run/per-collection
    // snapshots that copy a preset's sections at launch time.
    val isPreset = bool("is_preset")

    init {
        // Only presets compete for a name, and only within one owner's presets;
        // snapshots copy their source's name freely.
        uniqueIndex("configs_owner_name_uniq", ownerId, name) { isPreset eq true }
    }

    override val primaryKey = PrimaryKey(id)
}

object MainConfigsTable : Table("main_configs") {
    val configId = text("config_id").references(ConfigsTable.id)
    val vcs = text("vcs").check { vcs ->
        vcs inList VcsId.entries.map { it.name }
    }
    val issueSystem = text("issue_system").check { issueSystem ->
        issueSystem inList IssueSystemId.entries.map { it.name }
    }
    val jiraUrl = text("jira_url").default(DEFAULT_JIRA_URL)
    val codeChangeType = text("code_change_type").check { codeChangeType ->
        codeChangeType inList CodeChangeType.entries.map { type -> type.name }
    }
    val codeChangeCutoffMonths = integer("code_change_cutoff_months")

    override val primaryKey = PrimaryKey(configId)
}

object ConfigFiltersTable : Table("config_filters") {
    val id = text("id")
    val configId = text("config_id").references(ConfigsTable.id)
    val filterName = text("filter_name")
    val parametersJson = text("parameters_json").nullable()

    override val primaryKey = PrimaryKey(id)
}

object DockerConfigsTable : Table("docker_configs") {
    val configId = text("config_id").references(ConfigsTable.id)

    val dockerfileDirectory = text("dockerfile_directory")
    val dockerImageTag = text("docker_image_tag")
    val agentExplanation = text("agent_explanation").nullable()
    val buildPlatform = text("build_platform").nullable()
    val postCloneScript = text("post_clone_script").nullable()
    val isDockerInDocker = bool("is_docker_in_docker")
    val repositoryInImage = bool("repository_in_image").default(false)
    val skipContainerValidation = bool("skip_container_validation").default(false)
    val bazelTestlogs = text("bazel_testlogs").nullable()

    override val primaryKey = PrimaryKey(configId)
}

object DockerMountsTable : Table("docker_mounts") {
    val configId = text("config_id").references(ConfigsTable.id)
    val machinePath = text("machine_path")
    val containerPath = text("container_path")
    val createIfNotExists = bool("create_if_not_exists")
    val mountType = text("mount_type").check("docker_mounts_mount_type_check") { type ->
        type inList MountType.entries.map { it.name }
    }.default(MountType.BIND.name)

    init {
        uniqueIndex(
            "docker_mounts_uniq",
            configId, machinePath, containerPath
        )
    }

    override val primaryKey = PrimaryKey(configId, machinePath, containerPath)
}

object DockerEnvPassthroughTable : Table("docker_env_passthrough") {
    val configId = text("config_id").references(ConfigsTable.id)
    val name = text("name")

    override val primaryKey = PrimaryKey(configId, name)
}

object DockerGitCredentialsTable : Table("docker_git_credentials") {
    val configId = text("config_id").references(ConfigsTable.id)
    val host = text("host")
    val usernameEnv = text("username_env")
    val passwordEnv = text("password_env")

    override val primaryKey = PrimaryKey(configId, host)
}

object ExecutionValidationConfigsTable : Table("execution_validation_configs") {
    val configId = text("config_id").references(ConfigsTable.id)
    val cloneMethod = text("clone_method")
    val validationStrategy = text("validation_strategy")
    val imageSavingMethod = text("image_saving_method")
    val registryAddress = text("registry_address").nullable()
    val repositoryAddress = text("repository_address").nullable()
    val credentials = text("credentials").nullable().check("execution_validation_configs_credentials_check") { credentials ->
        credentials inList DockerRegistryCredentialType.entries.map { it.name }
    }
    val imageTag = text("image_tag").nullable()
    val maxRepairAttempts = integer("max_repair_attempts")
    // Null in rows saved before the column existed, which ran with housekeeping off.
    val cacheHousekeeping = jsonType<CacheHousekeepingConfig>("cache_housekeeping", storedConfigJson).nullable()
    val agentProfile = text("agent_profile").check("execution_validation_configs_agent_profile_check") { profile ->
        profile inList AgentProfile.entries.map { it.name }
    }.default(AgentProfile.STANDARD.name)
    val executionTimeoutMinutes = integer("execution_timeout_minutes").default(100)

    override val primaryKey = PrimaryKey(configId)
}

object TaskGenerationConfigsTable : Table("task_generation_configs") {
    val configId = text("config_id").references(ConfigsTable.id)
    val fetchVersion = bool("fetch_version")

    override val primaryKey = PrimaryKey(configId)
}
