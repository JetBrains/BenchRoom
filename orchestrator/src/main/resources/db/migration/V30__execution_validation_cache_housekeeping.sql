-- Stores execution_validation.cache_housekeeping, which ConfigRepository dropped, so a preset that went through the
-- orchestrator ran with housekeeping off. One JSON document, as only the pipeline interprets it.
--
-- NULL in the existing rows reads back as housekeeping off, the behaviour they ran with, and an older image that does
-- not write the column still inserts valid rows.
ALTER TABLE execution_validation_configs ADD COLUMN cache_housekeeping JSONB NULL;
