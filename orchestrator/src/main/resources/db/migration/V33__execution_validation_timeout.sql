-- Stores execution_validation.execution_timeout_minutes: the per-task timeout of a validation. 100, the model's default,
-- is what every existing preset and run config ran with, and an older image that does not write the column still
-- inserts valid rows.
ALTER TABLE execution_validation_configs ADD COLUMN execution_timeout_minutes INTEGER NOT NULL DEFAULT 100;
