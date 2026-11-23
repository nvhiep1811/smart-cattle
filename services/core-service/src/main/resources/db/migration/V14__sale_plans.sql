-- UC15 only: planning is neither a reservation nor an actual sale.
CREATE TABLE sale_plans (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id),
 name VARCHAR(150) NOT NULL CHECK(length(trim(name))>0), expected_sale_date DATE NOT NULL,
 selection_criteria VARCHAR(2000), note VARCHAR(2000),
 status VARCHAR(20) NOT NULL CHECK(status IN ('PLANNED','CANCELLED')),
 version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),
 created_by UUID NOT NULL REFERENCES users(id),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 cancel_reason VARCHAR(1000), cancelled_by UUID REFERENCES users(id), cancelled_at TIMESTAMPTZ,
 CHECK(status<>'CANCELLED' OR (length(trim(cancel_reason))>0 AND cancel_reason IS NOT NULL
     AND cancelled_by IS NOT NULL AND cancelled_at IS NOT NULL)),
 UNIQUE(farm_id,id)
);
CREATE INDEX idx_sale_plans_page ON sale_plans(farm_id,created_at DESC,id);

CREATE TABLE sale_plan_items (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL, sale_plan_id UUID NOT NULL, cattle_id UUID NOT NULL,
 position INTEGER NOT NULL CHECK(position>=0),
 -- Unconstrained NUMERIC plus checks reject excess precision instead of silently rounding inputs.
 expected_weight_kg NUMERIC CHECK(expected_weight_kg>0 AND expected_weight_kg<1000000000 AND scale(expected_weight_kg)<=3),
 expected_price_per_kg NUMERIC CHECK(expected_price_per_kg>=0 AND expected_price_per_kg<1000000000000000 AND scale(expected_price_per_kg)<=2),
 preparation_status VARCHAR(20) NOT NULL CHECK(preparation_status IN ('PLANNED','READY','REMOVED')),
 note VARCHAR(2000), created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 UNIQUE(sale_plan_id,cattle_id), UNIQUE(farm_id,id),
 FOREIGN KEY(farm_id,sale_plan_id) REFERENCES sale_plans(farm_id,id),
 FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id)
);
CREATE INDEX idx_sale_plan_items_cattle ON sale_plan_items(farm_id,cattle_id);
CREATE INDEX idx_sale_plan_items_selected ON sale_plan_items(farm_id,sale_plan_id,position,id)
 WHERE preparation_status<>'REMOVED';
