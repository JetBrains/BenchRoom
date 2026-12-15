-- Before webhooks, nothing outside smoke mode ever updated a build's status, so every existing build
-- still reads QUEUED (or RUNNING) whether it ended long ago, an hour ago, or is still going. Most
-- will never get a webhook, and without this they would show as queued forever.
--
-- All of them become UNKNOWN, with no age cut-off: UNKNOWN is not terminal, so a build that really
-- is still going moves on to RUNNING/FINISHED when its webhook arrives. The real outcome of the
-- others is still visible in TeamCity. Data only, safe under a rollback.
UPDATE builds
SET status        = 'UNKNOWN',
    error_message = 'Not tracked: this build predates TeamCity status tracking, see TeamCity for its outcome',
    updated_at    = now()
WHERE status IN ('QUEUED', 'RUNNING');
