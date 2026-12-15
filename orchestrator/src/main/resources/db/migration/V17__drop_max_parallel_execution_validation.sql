-- A validation build now validates its tasks one at a time, so runs no longer store how many at once.
--
-- Not safe under an image rollback: the previous image still writes this column when it creates or
-- continues a run, and those writes fail once it is gone.
ALTER TABLE pipeline_runs DROP COLUMN max_parallel_execution_validation;
