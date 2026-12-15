-- Stores the docker.json fields added for presets whose image already contains the repository:
-- before, ConfigRepository dropped them, so those presets ran with their defaults
-- (clone per task, bind mounts, no per-method results from test.xml, no environment passed to the container).
--
-- The defaults are the behaviour without these fields, so existing presets and run snapshots read back unchanged,
-- and an older image that does not write the columns still inserts valid rows.

ALTER TABLE docker_configs ADD COLUMN repository_in_image BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE docker_configs ADD COLUMN skip_container_validation BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE docker_configs ADD COLUMN bazel_testlogs TEXT NULL;

ALTER TABLE docker_mounts ADD COLUMN mount_type TEXT NOT NULL DEFAULT 'BIND';
ALTER TABLE docker_mounts ADD CONSTRAINT docker_mounts_mount_type_check CHECK (mount_type IN ('BIND', 'VOLUME'));

-- Names of host environment variables copied into the container; one row per name, like docker_mounts.
CREATE TABLE docker_env_passthrough (
    config_id TEXT,
    "name"    TEXT,
    CONSTRAINT pk_docker_env_passthrough PRIMARY KEY (config_id, "name"),
    CONSTRAINT fk_docker_env_passthrough_config_id__id FOREIGN KEY (config_id) REFERENCES configs (id) ON DELETE RESTRICT ON UPDATE RESTRICT
);
