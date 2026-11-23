-- Cho ăn in three steps (design 2026-11-15): the trough photographed and said Còn (feed left) or Hết (eaten up), the
-- bags poured (whole bags, the suggestion filled in), the bags photographed. A lot's ration follows its trough: three
-- days running eaten up add a bag to each meal, three days of leftovers take one off.
CREATE TABLE lot_feed_troughs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    farm_id UUID NOT NULL REFERENCES farms(id),
    production_batch_id UUID NOT NULL REFERENCES production_batches(id) ON DELETE CASCADE,
    feed_type_id UUID NOT NULL REFERENCES feed_types(id),
    fed_on DATE NOT NULL,
    trough VARCHAR(5) NOT NULL CHECK (trough IN ('LEFT', 'EMPTY')),
    work_task_id UUID REFERENCES work_tasks(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_lot_feed_troughs_lot ON lot_feed_troughs(production_batch_id, feed_type_id, fed_on);

-- The bags a meal on top of the plan's ration (negative: fewer), and the day of its last change.
CREATE TABLE lot_feed_appetite (
    farm_id UUID NOT NULL REFERENCES farms(id),
    production_batch_id UUID NOT NULL REFERENCES production_batches(id) ON DELETE CASCADE,
    feed_type_id UUID NOT NULL REFERENCES feed_types(id),
    bags INTEGER NOT NULL DEFAULT 0,
    since DATE NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (production_batch_id, feed_type_id)
);

-- Feedings not started yet take the new steps; work begun or done keeps what it was given.
UPDATE work_task_specs s
SET evidence = '[{"kind":"cam","label":"Ảnh máng trước khi đổ","optional":false},
                 {"kind":"trough","label":"Máng còn hay hết","optional":false},
                 {"kind":"num","label":"Số bao đã đổ","optional":false},
                 {"kind":"cam","label":"Ảnh các bao đã đổ","optional":false}]'::jsonb,
    updated_at = now()
FROM work_tasks w
WHERE w.farm_id = s.farm_id AND w.id = s.work_task_id AND s.task_type = 'feed'
  AND w.status = 'PLANNED' AND s.review_state = 'OPEN' AND s.submitted = '[]'::jsonb;
