-- An accepted task keeps its execution validation report, so a run that saves images can reuse an acceptance made
-- without one: the task then only waits for the image bake, which reads Docker in Docker and the git credential's
-- variables from the report.
--
-- Acceptances made before this are filled in from a dataset that still holds the accepted task with its report.
-- One no dataset holds that way keeps no report, and a run that needs an image validates its task again.
--
-- Safe under an image rollback: the previous image neither reads nor writes this nullable column.
ALTER TABLE validated_tasks ADD COLUMN execution_validation_report JSONB NULL;

UPDATE validated_tasks v
SET execution_validation_report = (
    SELECT t.execution_validation_report
    FROM task_instances t
    WHERE t.task_instance_id = v.task_instance_id
      AND t.validation_strategy = v.validation_strategy
      AND t.status = 'SUCCESS'
      AND t.execution_validation_report IS NOT NULL
    ORDER BY t.updated_at DESC
    LIMIT 1
);
