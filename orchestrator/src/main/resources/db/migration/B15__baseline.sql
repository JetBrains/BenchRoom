-- Flyway baseline migration for the schema represented by this source snapshot. Flyway applies it
-- only to an empty database, followed by the versioned migrations above 15.
--
-- Treat this file as immutable after the public snapshot is established. Add later schema changes
-- in versioned migrations alongside the matching change in `Tables.kt`.

-- Required for UUID generation in later schema operations.
CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE users (
    id            TEXT PRIMARY KEY,
    email         TEXT NOT NULL,
    "role"        TEXT DEFAULT 'USER' NOT NULL,
    created_at    TIMESTAMP NOT NULL,
    updated_at    TIMESTAMP NOT NULL,
    last_login_at TIMESTAMP NULL,
    CONSTRAINT users_role_check CHECK ("role" IN ('USER', 'ADMIN'))
);
CREATE UNIQUE INDEX users_email_uniq ON users (email);

CREATE TABLE configs (
    id          TEXT PRIMARY KEY,
    "name"      TEXT NOT NULL,
    description TEXT NULL,
    owner_id    TEXT NOT NULL,
    created_at  TIMESTAMP NOT NULL,
    updated_at  TIMESTAMP NOT NULL,
    is_preset   BOOLEAN NOT NULL,
    CONSTRAINT configs_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES users (id) ON DELETE NO ACTION ON UPDATE NO ACTION
);
CREATE UNIQUE INDEX configs_owner_name_uniq ON configs (owner_id, "name") WHERE configs.is_preset = TRUE;
CREATE INDEX configs_owner_idx ON configs (owner_id);

CREATE TABLE main_configs (
    config_id                 TEXT PRIMARY KEY,
    vcs                       TEXT NOT NULL,
    issue_system              TEXT NOT NULL,
    jira_url                  TEXT DEFAULT 'https://issues.apache.org/jira/' NOT NULL,
    code_change_type          TEXT NOT NULL,
    code_change_cutoff_months INT NOT NULL,
    CONSTRAINT fk_main_configs_config_id__id FOREIGN KEY (config_id) REFERENCES configs (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT check_main_configs_0 CHECK (vcs IN ('GITHUB')),
    CONSTRAINT check_main_configs_1 CHECK (issue_system IN ('GITHUB', 'YOUTRACK', 'JIRA')),
    CONSTRAINT check_main_configs_2 CHECK (code_change_type IN ('COMMIT', 'PR'))
);

CREATE TABLE config_filters (
    id              TEXT PRIMARY KEY,
    config_id       TEXT NOT NULL,
    filter_name     TEXT NOT NULL,
    parameters_json TEXT NULL,
    CONSTRAINT fk_config_filters_config_id__id FOREIGN KEY (config_id) REFERENCES configs (id) ON DELETE RESTRICT ON UPDATE RESTRICT
);

CREATE TABLE docker_configs (
    config_id            TEXT PRIMARY KEY,
    dockerfile_directory TEXT NOT NULL,
    docker_image_tag     TEXT NOT NULL,
    agent_explanation    TEXT NULL,
    build_platform       TEXT NULL,
    post_clone_script    TEXT NULL,
    is_docker_in_docker  BOOLEAN NOT NULL,
    CONSTRAINT fk_docker_configs_config_id__id FOREIGN KEY (config_id) REFERENCES configs (id) ON DELETE RESTRICT ON UPDATE RESTRICT
);

CREATE TABLE docker_mounts (
    config_id            TEXT,
    machine_path         TEXT,
    container_path       TEXT,
    create_if_not_exists BOOLEAN NOT NULL,
    CONSTRAINT pk_docker_mounts PRIMARY KEY (config_id, machine_path, container_path),
    CONSTRAINT fk_docker_mounts_config_id__id FOREIGN KEY (config_id) REFERENCES configs (id) ON DELETE RESTRICT ON UPDATE RESTRICT
);
ALTER TABLE docker_mounts ADD CONSTRAINT docker_mounts_uniq UNIQUE (config_id, machine_path, container_path);

CREATE TABLE execution_validation_configs (
    config_id           TEXT PRIMARY KEY,
    clone_method        TEXT NOT NULL,
    validation_strategy TEXT NOT NULL,
    image_saving_method TEXT NOT NULL,
    registry_address    TEXT NULL,
    repository_address  TEXT NULL,
    credentials         TEXT NULL,
    image_tag           TEXT NULL,
    max_repair_attempts INT NOT NULL,
    CONSTRAINT fk_execution_validation_configs_config_id__id FOREIGN KEY (config_id) REFERENCES configs (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT execution_validation_configs_credentials_check CHECK (credentials IN ('GAR'))
);

CREATE TABLE task_generation_configs (
    config_id     TEXT PRIMARY KEY,
    fetch_version BOOLEAN NOT NULL,
    CONSTRAINT fk_task_generation_configs_config_id__id FOREIGN KEY (config_id) REFERENCES configs (id) ON DELETE RESTRICT ON UPDATE RESTRICT
);

CREATE TABLE collections (
    id         TEXT PRIMARY KEY,
    tag        TEXT NOT NULL,
    owner_id   TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT collections_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES users (id) ON DELETE NO ACTION ON UPDATE NO ACTION
);
CREATE UNIQUE INDEX collections_owner_tag_uniq ON collections (owner_id, tag);
CREATE INDEX collections_owner_idx ON collections (owner_id);

CREATE TABLE pipeline_runs (
    id                                TEXT PRIMARY KEY,
    owner_id                          TEXT NOT NULL,
    run_type                          TEXT NOT NULL,
    max_tasks_to_find                 INT NULL,
    max_tasks_to_validate             INT NULL,
    max_parallel_execution_validation INT NULL,
    max_parallel_team_city_builds     INT NULL,
    collection_id                     TEXT NOT NULL,
    config_id                         TEXT NOT NULL,
    specific_commit_hashes            JSONB NULL,
    specific_pr_numbers               JSONB NULL,
    specific_repo_identifiers         JSONB NULL,
    unfinished_candidates             JSONB NULL,
    created_at                        TIMESTAMP NOT NULL,
    updated_at                        TIMESTAMP NOT NULL,
    CONSTRAINT pipeline_runs_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES users (id) ON DELETE NO ACTION ON UPDATE NO ACTION,
    CONSTRAINT fk_pipeline_runs_collection_id__id FOREIGN KEY (collection_id) REFERENCES collections (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_pipeline_runs_config_id__id FOREIGN KEY (config_id) REFERENCES configs (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT pipeline_runs_run_type_check CHECK (run_type IN ('SEARCH', 'VALIDATION', 'SEARCH_VALIDATE'))
);
CREATE INDEX pipeline_runs_owner_idx ON pipeline_runs (owner_id);

CREATE TABLE validation_batches (
    id              TEXT PRIMARY KEY,
    pipeline_run_id TEXT NOT NULL,
    batch_index     INT NOT NULL,
    created_at      TIMESTAMP NOT NULL,
    updated_at      TIMESTAMP NOT NULL,
    CONSTRAINT fk_validation_batches_pipeline_run_id__id FOREIGN KEY (pipeline_run_id) REFERENCES pipeline_runs (id) ON DELETE RESTRICT ON UPDATE RESTRICT
);

CREATE TABLE builds (
    id                  TEXT PRIMARY KEY,
    build_config_id     TEXT NOT NULL,
    pipeline_run_id     TEXT NOT NULL,
    validation_batch_id TEXT NULL,
    status              TEXT NOT NULL,
    created_at          TIMESTAMP NOT NULL,
    updated_at          TIMESTAMP NOT NULL,
    error_message       TEXT NULL,
    CONSTRAINT fk_builds_pipeline_run_id__id FOREIGN KEY (pipeline_run_id) REFERENCES pipeline_runs (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_builds_validation_batch_id__id FOREIGN KEY (validation_batch_id) REFERENCES validation_batches (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT builds_status_check CHECK (status IN ('QUEUED', 'RUNNING', 'FINISHED', 'UNKNOWN'))
);

CREATE TABLE repositories (
    repo     TEXT PRIMARY KEY,
    http_url TEXT NULL,
    ssh_url  TEXT NULL
);

CREATE TABLE commits (
    id   TEXT PRIMARY KEY,
    repo TEXT NOT NULL,
    sha  TEXT NOT NULL,
    CONSTRAINT fk_commits_repo__repo FOREIGN KEY (repo) REFERENCES repositories (repo) ON DELETE RESTRICT ON UPDATE RESTRICT
);
ALTER TABLE commits ADD CONSTRAINT commits_repo_sha_uniq UNIQUE (repo, sha);

CREATE TABLE pull_requests (
    id       TEXT PRIMARY KEY,
    repo     TEXT NOT NULL,
    "number" INT NOT NULL,
    url      TEXT NOT NULL,
    CONSTRAINT fk_pull_requests_repo__repo FOREIGN KEY (repo) REFERENCES repositories (repo) ON DELETE RESTRICT ON UPDATE RESTRICT
);
ALTER TABLE pull_requests ADD CONSTRAINT pull_requests_repo_number_uniq UNIQUE (repo, "number");

CREATE TABLE task_instances (
    id                       TEXT NOT NULL,
    task_instance_id         TEXT NOT NULL,
    collection_id            TEXT NOT NULL,
    team_city_build_id       TEXT NULL,
    batch_id                 TEXT NULL,
    repo                     TEXT NOT NULL,
    commit_id                TEXT NULL,
    pull_request_id          TEXT NULL,
    status                   TEXT NOT NULL,
    attempt                  INT DEFAULT 0 NOT NULL,
    issue_numbers            JSONB NULL,
    change_id                TEXT NOT NULL,
    is_commit                BOOLEAN NOT NULL,
    base_commit_id           TEXT NOT NULL,
    code_patch               TEXT NOT NULL,
    test_patch               TEXT NULL,
    problem_statement        TEXT NULL,
    hints_text               TEXT NULL,
    fail_to_pass_test_suites JSONB NULL,
    pass_to_pass_test_suites JSONB NULL,
    "version"                TEXT NULL,
    repo_url                 TEXT NULL,
    tags                     JSONB NULL,
    code_change_created_at   TIMESTAMP NOT NULL,
    created_at               TIMESTAMP NOT NULL,
    updated_at               TIMESTAMP NOT NULL,
    CONSTRAINT fk_task_instances_collection_id__id FOREIGN KEY (collection_id) REFERENCES collections (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_task_instances_team_city_build_id__id FOREIGN KEY (team_city_build_id) REFERENCES builds (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_task_instances_batch_id__id FOREIGN KEY (batch_id) REFERENCES validation_batches (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_task_instances_repo__repo FOREIGN KEY (repo) REFERENCES repositories (repo) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_task_instances_commit_id__id FOREIGN KEY (commit_id) REFERENCES commits (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_task_instances_pull_request_id__id FOREIGN KEY (pull_request_id) REFERENCES pull_requests (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_task_instances_base_commit_id__id FOREIGN KEY (base_commit_id) REFERENCES commits (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT check_task_instances_0 CHECK (status IN ('PENDING', 'RUNNING', 'SUCCESS', 'FAILED')),
    CONSTRAINT task_instances_commit_or_pr_check CHECK (((commit_id IS NULL) AND (pull_request_id IS NOT NULL)) OR ((commit_id IS NOT NULL) AND (pull_request_id IS NULL)))
);
ALTER TABLE task_instances ADD CONSTRAINT taskInstanceId_uniq UNIQUE (task_instance_id);

CREATE TABLE environment (
    task_instance_id       TEXT PRIMARY KEY,
    dockerfile_content     TEXT NOT NULL,
    image_url              TEXT NULL,
    post_clone_script      TEXT NULL,
    post_clone_script_name TEXT NULL,
    CONSTRAINT fk_environment_task_instance_id__task_instance_id FOREIGN KEY (task_instance_id) REFERENCES task_instances (task_instance_id) ON DELETE RESTRICT ON UPDATE RESTRICT
);

CREATE TABLE issues (
    repo     TEXT,
    "number" INT,
    CONSTRAINT pk_issues PRIMARY KEY (repo, "number"),
    CONSTRAINT fk_issues_repo__repo FOREIGN KEY (repo) REFERENCES repositories (repo) ON DELETE RESTRICT ON UPDATE RESTRICT
);

CREATE TABLE execution_validation_memory (
    task_instance_id TEXT PRIMARY KEY,
    status           TEXT NOT NULL,
    "comment"        TEXT NULL,
    created_at       TIMESTAMP NOT NULL,
    updated_at       TIMESTAMP NOT NULL,
    CONSTRAINT check_execution_validation_memory_0 CHECK (status IN ('ACCEPTED', 'REJECTED'))
);

CREATE TABLE project_setup_commands (
    repo           TEXT PRIMARY KEY,
    setup_commands JSONB NOT NULL,
    created_at     TIMESTAMP NOT NULL,
    updated_at     TIMESTAMP NOT NULL,
    CONSTRAINT fk_project_setup_commands_repo__repo FOREIGN KEY (repo) REFERENCES repositories (repo) ON DELETE RESTRICT ON UPDATE RESTRICT
);
