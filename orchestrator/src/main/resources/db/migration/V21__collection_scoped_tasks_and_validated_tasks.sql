-- Lets a task be collected into any number of collections, and shares accepted validations between them:
--
--   task_instances    one row per task per collection, holding everything that collection knows about
--                     it: content, status, the strategy it was validated with and its results. The
--                     `environment` table, keyed by the task alone, is folded into it.
--   validated_tasks   one row per task and validation strategy: the results of the latest acceptance,
--                     owned by no collection. A run reusing existing tasks copies them instead of
--                     validating the task again.
--   pipeline_runs     whether the run reuses existing tasks at all.
--
-- `execution_validation_memory` is dropped. Its acceptances carried no results, which every accepted
-- task still holds and validated_tasks takes from it; its rejections no longer skip a validation.
--
-- NOT safe under an image rollback: the previous image reads the environment and the memory this drops.

-- ─── 1. Runs choose whether to reuse existing tasks ─────────────────────────
ALTER TABLE pipeline_runs ADD COLUMN reuse_existing_tasks BOOLEAN DEFAULT TRUE NOT NULL;

-- ─── 2. A task's environment and strategy live on its row ───────────────────
ALTER TABLE task_instances
    ADD COLUMN validation_strategy    TEXT NULL,
    ADD COLUMN dockerfile_content     TEXT NULL,
    ADD COLUMN image_url              TEXT NULL,
    ADD COLUMN post_clone_script      TEXT NULL,
    ADD COLUMN post_clone_script_name TEXT NULL,
    ADD CONSTRAINT task_instances_validation_strategy_check
        CHECK (validation_strategy IN ('SWE_BENCH', 'BUILDABLE_CHECK'));

UPDATE task_instances t
SET dockerfile_content     = e.dockerfile_content,
    image_url              = e.image_url,
    post_clone_script      = e.post_clone_script,
    post_clone_script_name = e.post_clone_script_name
FROM environment e
WHERE e.task_instance_id = t.task_instance_id;

-- The strategy of the run whose batch validated the task. A task validated outside a run keeps none.
UPDATE task_instances t
SET validation_strategy = c.validation_strategy
FROM validation_batches b
JOIN pipeline_runs r ON r.id = b.pipeline_run_id
JOIN execution_validation_configs c ON c.config_id = r.config_id
WHERE b.id = t.batch_id
  AND t.status IN ('SUCCESS', 'FAILED');

DROP TABLE environment;

-- ─── 3. A task id is unique within a collection only ────────────────────────
ALTER TABLE task_instances DROP CONSTRAINT taskInstanceId_uniq;
ALTER TABLE task_instances ADD CONSTRAINT task_instances_collection_task_uniq UNIQUE (collection_id, task_instance_id);

-- ─── 4. Accepted validations are shared ─────────────────────────────────────
CREATE TABLE validated_tasks (
    task_instance_id         TEXT NOT NULL,
    validation_strategy      TEXT NOT NULL,
    fail_to_pass_test_suites JSONB NOT NULL,
    pass_to_pass_test_suites JSONB NOT NULL,
    dockerfile_content       TEXT NOT NULL,
    image_url                TEXT NULL,
    post_clone_script        TEXT NULL,
    post_clone_script_name   TEXT NULL,
    created_at               TIMESTAMP NOT NULL,
    updated_at               TIMESTAMP NOT NULL,
    CONSTRAINT pk_validated_tasks PRIMARY KEY (task_instance_id, validation_strategy),
    CONSTRAINT validated_tasks_validation_strategy_check CHECK (validation_strategy IN ('SWE_BENCH', 'BUILDABLE_CHECK'))
);

-- Only an accepted task whose strategy is known and whose results are complete can stand in for
-- validating it again. Task ids were unique until step 3, so no two rows share a key.
INSERT INTO validated_tasks (task_instance_id, validation_strategy, fail_to_pass_test_suites,
                             pass_to_pass_test_suites, dockerfile_content, image_url, post_clone_script,
                             post_clone_script_name, created_at, updated_at)
SELECT task_instance_id, validation_strategy, fail_to_pass_test_suites,
       COALESCE(pass_to_pass_test_suites, '[]'::jsonb), dockerfile_content, image_url, post_clone_script,
       post_clone_script_name, updated_at, updated_at
FROM task_instances
WHERE status = 'SUCCESS'
  AND validation_strategy IS NOT NULL
  AND fail_to_pass_test_suites IS NOT NULL
  AND dockerfile_content IS NOT NULL;

DROP TABLE execution_validation_memory;
