-- Runs no longer record the candidates a search could not finish checking: nothing read the list back.
--
-- Not safe under an image rollback: the previous image reads and writes this column, and fails once it is gone.
ALTER TABLE pipeline_runs DROP COLUMN unfinished_candidates;
