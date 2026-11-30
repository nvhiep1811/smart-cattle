-- Work not handed in yet takes the catalogue's new steps (design 2026-11-30), so today's work reads like work handed out
-- from now on. Only work still holding the old default steps changes; an owner's own steps are left alone.
--   Cho uống: the tick alone becomes the trough before (photo), left or empty, the trough after (photo). The tick sent
--             sat where the first photo now is, so what was sent is let go (no photo was ever bound to it).
--   Dọn chuồng, Vệ sinh: one photo becomes a photo before and one after; a photo already taken stays as the one before.
UPDATE work_task_specs s
SET evidence = '[{"kind":"cam","label":"Ảnh máng trước khi châm","optional":false},
                 {"kind":"trough","label":"Máng còn nước hay hết","optional":false},
                 {"kind":"cam","label":"Ảnh máng sau khi châm","optional":false}]'::jsonb,
    submitted = '[]'::jsonb
FROM work_tasks w
WHERE w.farm_id = s.farm_id AND w.id = s.work_task_id
  AND s.task_type = 'water' AND w.status IN ('PLANNED', 'IN_PROGRESS') AND s.review_state IN ('OPEN', 'RETURNED')
  AND s.evidence = '[{"kind":"ok","label":"Máng sạch, đủ nước","optional":false}]'::jsonb;

UPDATE work_task_specs s
SET evidence = '[{"kind":"cam","label":"Ảnh nền chuồng trước khi dọn","optional":false},
                 {"kind":"cam","label":"Ảnh nền chuồng sau khi dọn","optional":false}]'::jsonb
FROM work_tasks w
WHERE w.farm_id = s.farm_id AND w.id = s.work_task_id
  AND s.task_type = 'clean' AND w.status IN ('PLANNED', 'IN_PROGRESS') AND s.review_state IN ('OPEN', 'RETURNED')
  AND s.evidence = '[{"kind":"cam","label":"Ảnh nền chuồng","optional":false}]'::jsonb;

UPDATE work_task_specs s
SET evidence = '[{"kind":"cam","label":"Ảnh trước khi phun","optional":false},
                 {"kind":"cam","label":"Ảnh sau khi phun","optional":false}]'::jsonb
FROM work_tasks w
WHERE w.farm_id = s.farm_id AND w.id = s.work_task_id
  AND s.task_type = 'sanit' AND w.status IN ('PLANNED', 'IN_PROGRESS') AND s.review_state IN ('OPEN', 'RETURNED')
  AND s.evidence = '[{"kind":"cam","label":"Ảnh","optional":false}]'::jsonb;
