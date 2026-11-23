-- The app takes photos, not videos: work not handed in yet that asks for a video (a vaccination's default asked for
-- one) asks for a photo in its place. Work already handed in keeps what it was given.
UPDATE work_task_specs s
SET evidence = (
        SELECT jsonb_agg(CASE WHEN e->>'kind' = 'vid'
                    THEN jsonb_build_object('kind', 'cam', 'label', 'Ảnh tiêm',
                                            'optional', COALESCE((e->>'optional')::boolean, false))
                    ELSE e END ORDER BY ord)
        FROM jsonb_array_elements(s.evidence) WITH ORDINALITY AS x(e, ord)),
    updated_at = now()
WHERE s.review_state IN ('OPEN', 'RETURNED')
  AND s.evidence @> '[{"kind": "vid"}]'::jsonb;
