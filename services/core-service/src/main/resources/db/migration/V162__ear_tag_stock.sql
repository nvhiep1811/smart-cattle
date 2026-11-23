-- The ear-tag stock (kho thẻ tai): tags the farm bought in. A tag's state is read from the herd, not stored: worn by a
-- live cow of that code, used by a cow sold or gone (never handed out again), lost when written off, else free.
CREATE TABLE ear_tags (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    code VARCHAR(80) NOT NULL CHECK (length(trim(code)) > 0),
    lost_at TIMESTAMPTZ,
    lost_note VARCHAR(300),
    created_by UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (farm_id, code)
);
