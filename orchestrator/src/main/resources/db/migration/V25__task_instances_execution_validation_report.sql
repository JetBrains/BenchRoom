-- Validation saves each stage's results on the task, so a run that stops resumes after the last finished stage. The
-- Dockerfile stage needs more of the execution stage's report than the test columns hold, so the report is kept too.
--
-- Safe under an image rollback: the previous image neither reads nor writes this nullable column.
ALTER TABLE task_instances ADD COLUMN execution_validation_report JSONB NULL;
