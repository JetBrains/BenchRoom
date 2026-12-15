-- Stores git_credentials of docker.json: per host, the names of the host environment variables that hold the login git
-- uses for https://<host>. Without them a preset that went through the orchestrator fetched over HTTPS without a login.
-- Only the variables' names are stored, never their values. One row per host, like docker_env_passthrough.
CREATE TABLE docker_git_credentials (
    config_id    TEXT,
    host         TEXT,
    username_env TEXT NOT NULL,
    password_env TEXT NOT NULL,
    CONSTRAINT pk_docker_git_credentials PRIMARY KEY (config_id, host),
    CONSTRAINT fk_docker_git_credentials_config_id__id FOREIGN KEY (config_id) REFERENCES configs (id) ON DELETE RESTRICT ON UPDATE RESTRICT
);
