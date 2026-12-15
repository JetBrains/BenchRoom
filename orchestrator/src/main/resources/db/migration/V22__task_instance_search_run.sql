-- Records which search run found each task, so a search run's page lists its own tasks instead of
-- its whole dataset. batch_id cannot carry this: it is the validation assignment, which validation
-- overwrites and a stopped build clears, while the finding run never changes.
--
-- Tasks found before this migration have no record of their run, and nothing to derive it from, so
-- their search_run_id stays null. tracks_found_tasks tells such runs apart from a new search run
-- that has not found anything yet: only runs created from now on set it.
--
-- Additive only: an image rollback keeps working. Runs it creates read as untracked, which is true.
ALTER TABLE task_instances ADD COLUMN search_run_id TEXT NULL;
ALTER TABLE task_instances ADD CONSTRAINT fk_task_instances_search_run_id__id
    FOREIGN KEY (search_run_id) REFERENCES pipeline_runs (id) ON DELETE RESTRICT ON UPDATE RESTRICT;
CREATE INDEX task_instances_search_run_idx ON task_instances (search_run_id);

ALTER TABLE pipeline_runs ADD COLUMN tracks_found_tasks BOOLEAN DEFAULT FALSE NOT NULL;
