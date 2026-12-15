-- Deduplicating a search against its dataset is no longer a PR filter: it is on by default for every
-- search, PRs and commits alike, and a run turns it off with its `reuse_existing_tasks` parameter
-- (added by V21). The stored filter rows have nothing left to switch.
--
-- Data only, so it is safe under an image rollback: the previous config model reads a missing
-- filter as absent, and the next save from the UI persists that.
DELETE FROM config_filters WHERE filter_name = 'pr_search.not_already_in_dataset_filter';
