-- A shared acceptance keeps what the image bake of a reused task needs in their own columns instead of the whole
-- execution validation report: the actions done in the container, the image it started from and the setup commands.
-- The tests are already in fail_to_pass_test_suites and pass_to_pass_test_suites, and the report is rebuilt from both.
--
-- A report V27 kept is split into the new columns. One that lacks any of the three parts gives none, and a run that
-- needs an image validates its task again, as for an acceptance without a report.
--
-- Not safe under a rollback to an image that reads execution_validation_report here, which only dev ran (0.13.4-dev).
ALTER TABLE validated_tasks
    ADD COLUMN actions JSONB NULL,
    ADD COLUMN base_image JSONB NULL,
    ADD COLUMN setup_commands JSONB NULL;

UPDATE validated_tasks
SET actions        = execution_validation_report -> 'actions',
    base_image     = execution_validation_report -> 'baseImage',
    setup_commands = execution_validation_report -> 'setupCommands'
WHERE execution_validation_report -> 'actions' IS NOT NULL
  AND execution_validation_report -> 'baseImage' IS NOT NULL
  AND execution_validation_report -> 'setupCommands' IS NOT NULL;

ALTER TABLE validated_tasks DROP COLUMN execution_validation_report;
