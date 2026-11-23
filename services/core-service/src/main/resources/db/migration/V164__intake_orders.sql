-- An intake (nhập bò) the owner gives as a work task: the cows coming in, one line per ear tag from the stock, each to be
-- weighed, its temperature taken, its condition (healthy or the signs it shows) and barn chosen by the people doing it.
CREATE TABLE intake_orders (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    work_task_id UUID NOT NULL UNIQUE,
    breed VARCHAR(100) NOT NULL CHECK (length(trim(breed)) > 0),
    care_template_id UUID,
    barn_id UUID,
    source VARCHAR(200),
    price_per_head NUMERIC(14, 2) CHECK (price_per_head IS NULL OR price_per_head >= 0),
    sex VARCHAR(10) CHECK (sex IS NULL OR sex IN ('MALE', 'FEMALE')),
    note VARCHAR(500),
    created_by UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE intake_order_lines (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    order_id UUID NOT NULL REFERENCES intake_orders(id) ON DELETE CASCADE,
    position INTEGER NOT NULL CHECK (position >= 0),
    ear_tag_code VARCHAR(80) NOT NULL,
    weight_kg NUMERIC(7, 2) CHECK (weight_kg IS NULL OR weight_kg > 0),
    temperature NUMERIC(4, 1),
    healthy BOOLEAN,
    signs JSONB NOT NULL DEFAULT '[]'::jsonb,
    barn_id UUID,
    recorded_at TIMESTAMP,
    recorded_by UUID,
    cattle_id UUID,
    UNIQUE (order_id, position),
    UNIQUE (order_id, ear_tag_code)
);
CREATE INDEX idx_intake_lines_tag ON intake_order_lines(farm_id, ear_tag_code);
