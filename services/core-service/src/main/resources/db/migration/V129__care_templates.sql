-- Care templates (mẫu chăm sóc): a day calendar of fixed tasks with named phases. Applying one to a lot stores
-- a snapshot, so later edits of the template never move a lot already being raised on it.
CREATE TABLE care_templates (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    name VARCHAR(150) NOT NULL CHECK (length(trim(name)) > 0),
    length_days INTEGER NOT NULL CHECK (length_days BETWEEN 1 AND 366),
    phases JSONB NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(phases) = 'array'),
    tasks JSONB NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(tasks) = 'array'),
    created_by UUID NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by UUID NOT NULL REFERENCES users(id),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (farm_id, id)
);
CREATE INDEX idx_care_templates_farm ON care_templates(farm_id, updated_at DESC);

CREATE TABLE production_batch_care_plans (
    production_batch_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    template_id UUID REFERENCES care_templates(id) ON DELETE SET NULL,
    template_name VARCHAR(150) NOT NULL,
    length_days INTEGER NOT NULL CHECK (length_days BETWEEN 1 AND 366),
    start_date DATE NOT NULL,
    phases JSONB NOT NULL CHECK (jsonb_typeof(phases) = 'array'),
    tasks JSONB NOT NULL CHECK (jsonb_typeof(tasks) = 'array'),
    applied_by UUID NOT NULL REFERENCES users(id),
    applied_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (farm_id, production_batch_id) REFERENCES production_batches(farm_id, id) ON DELETE CASCADE
);
CREATE INDEX idx_batch_care_plans_template ON production_batch_care_plans(farm_id, template_id);
