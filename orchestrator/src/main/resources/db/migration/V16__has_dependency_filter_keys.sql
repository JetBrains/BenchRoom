-- Rewrites stored repo-search dependency filters into the shape the config model declares today.
--
-- Data only, so it is safe under an image rollback. Nothing in the code reads the old key names, so
-- skipping it fails quietly rather than loudly: the filters read back empty, and the next save from
-- the UI persists that.
--
-- ─── 1. has_dependency_filter: `dependencies` → `has_all_dependencies` ───────
-- `dependencies` meant "all must be present", so a rename is the whole conversion:
-- `has_at_least_one_dependencies` stays absent and the model's default supplies it. The two names
-- never coexist — rows are written by encoding the config model, which had one name or the other.
UPDATE config_filters
SET parameters_json = (
    (parameters_json::jsonb - 'dependencies')
    || jsonb_build_object('has_all_dependencies', parameters_json::jsonb -> 'dependencies')
)::text
WHERE filter_name LIKE '%.has_dependency_filter'
  AND parameters_json IS NOT NULL
  AND jsonb_typeof(parameters_json::jsonb -> 'dependencies') = 'array';

-- ─── 2. has_parent_dependency_filter: `dependency` → `has_at_least_one_parent_dependencies` ───
-- The nullable `dependency` string became a list, so "unconstrained" is an empty list instead of a
-- null/blank pair of sentinels. `""` and null both collapse into `[]`, written rather than left
-- absent to keep the stored parameters complete for SearchFilterSerializer.toNamedFilters.
UPDATE config_filters
SET parameters_json = (
    (parameters_json::jsonb - 'dependency')
    || jsonb_build_object(
           'has_at_least_one_parent_dependencies',
           CASE
               WHEN jsonb_typeof(parameters_json::jsonb -> 'dependency') = 'string'
                    AND btrim(parameters_json::jsonb ->> 'dependency') <> ''
                   THEN jsonb_build_array(parameters_json::jsonb -> 'dependency')
               ELSE '[]'::jsonb
           END
       )
)::text
WHERE filter_name LIKE '%.has_parent_dependency_filter'
  AND parameters_json IS NOT NULL
  -- jsonb_exists rather than `?`: an IntelliJ query console reads `?` as a bind placeholder.
  AND jsonb_exists(parameters_json::jsonb, 'dependency');
