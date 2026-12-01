-- Provenance on daily_feed_logs: link task-produced feedings back to their work task and actual feeder,
-- and allow replacement rows for non-schedule feed logs (for audited price corrections).
ALTER TABLE daily_feed_logs
    ADD COLUMN work_task_id UUID,
    ADD COLUMN fed_by UUID REFERENCES users(id),
    ADD CONSTRAINT fk_daily_feed_logs_work_task
        FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id) ON DELETE SET NULL (work_task_id);

-- Keep strict schedule invariants when schedule_id IS NOT NULL, while allowing price-correction replacements
-- on task-based or manual feed logs (where schedule_id IS NULL).
ALTER TABLE daily_feed_logs DROP CONSTRAINT ck_feed_replacement;
ALTER TABLE daily_feed_logs ADD CONSTRAINT ck_feed_replacement CHECK (
    (predecessor_id IS NULL AND replacement_reason IS NULL)
    OR (predecessor_id IS NOT NULL
        AND predecessor_id <> id
        AND replacement_reason IS NOT NULL
        AND length(btrim(replacement_reason)) > 0
        AND (schedule_id IS NULL OR (occurrence_at IS NOT NULL AND fed_at >= occurrence_at)))
);

-- Backfill provenance for historical accepted feed tasks and manual logs.
DO $$
DECLARE
    matched_tasks INTEGER := 0;
    unmatched_tasks INTEGER := 0;
BEGIN
    WITH candidates AS (
        SELECT l.id AS log_id,
               s.work_task_id,
               coalesce(s.handed_in_by, l.created_by) AS feeder_id,
               row_number() OVER (
                   PARTITION BY l.id
                   ORDER BY (s.production_batch_id = l.production_batch_id) DESC NULLS LAST, s.work_task_id
               ) AS rn
        FROM daily_feed_logs l
        JOIN work_task_specs s
          ON s.farm_id = l.farm_id
         AND s.task_type = 'feed'
         AND s.handed_in_at = l.fed_at
         AND (
             s.production_batch_id = l.production_batch_id
             OR (
                 s.production_batch_id IS NULL
                 AND EXISTS (
                     SELECT 1 FROM lot_feed_troughs t
                     WHERE t.farm_id = l.farm_id
                       AND t.work_task_id = s.work_task_id
                       AND t.production_batch_id = l.production_batch_id
                 )
             )
         )
        WHERE l.work_task_id IS NULL
          AND l.note LIKE 'Việc cho ăn đã duyệt%'
    )
    UPDATE daily_feed_logs l
       SET work_task_id = c.work_task_id,
           fed_by = c.feeder_id
      FROM candidates c
     WHERE l.id = c.log_id
       AND c.rn = 1;
    GET DIAGNOSTICS matched_tasks = ROW_COUNT;

    SELECT count(*) INTO unmatched_tasks
    FROM daily_feed_logs
    WHERE work_task_id IS NULL
      AND note LIKE 'Việc cho ăn đã duyệt%';

    -- Manual logs (not produced by a feed task) were fed by their creator.
    UPDATE daily_feed_logs
       SET fed_by = created_by
     WHERE fed_by IS NULL
       AND (note IS NULL OR note NOT LIKE 'Việc cho ăn đã duyệt%');

    RAISE NOTICE 'V246 daily_feed_logs backfill: matched_tasks=%, unmatched_tasks=%', matched_tasks, unmatched_tasks;
END;
$$;

CREATE INDEX idx_daily_feed_logs_batch_fed_at
    ON daily_feed_logs(farm_id, production_batch_id, fed_at DESC)
    WHERE production_batch_id IS NOT NULL;

CREATE INDEX idx_daily_feed_logs_work_task
    ON daily_feed_logs(farm_id, work_task_id)
    WHERE work_task_id IS NOT NULL;
