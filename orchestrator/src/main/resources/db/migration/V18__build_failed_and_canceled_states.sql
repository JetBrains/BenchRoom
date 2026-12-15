-- TeamCity webhooks report a failed or canceled build, which the original check did not admit.
-- Additive only: an image rollback keeps working, it just cannot read rows in the new states.
ALTER TABLE builds DROP CONSTRAINT builds_status_check;
ALTER TABLE builds ADD CONSTRAINT builds_status_check
    CHECK (status IN ('QUEUED', 'RUNNING', 'FINISHED', 'FAILED', 'CANCELED', 'UNKNOWN'));
