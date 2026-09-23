ALTER TABLE sale_plans DROP CONSTRAINT sale_plans_status_check;
ALTER TABLE sale_plans ADD CONSTRAINT sale_plans_status_check CHECK(status IN ('PLANNED','PARTIALLY_SOLD','COMPLETED','CANCELLED'));
ALTER TABLE sale_plan_items DROP CONSTRAINT sale_plan_items_preparation_status_check;
ALTER TABLE sale_plan_items ADD CONSTRAINT sale_plan_items_preparation_status_check CHECK(preparation_status IN ('PLANNED','READY','REMOVED','SOLD'));
ALTER TABLE sale_plan_items ADD CONSTRAINT uq_sale_plan_item_cattle UNIQUE(farm_id,id,cattle_id);

CREATE TABLE sale_transactions (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), sold_at TIMESTAMP NOT NULL,
 buyer_info VARCHAR(2000), document_code VARCHAR(150), note VARCHAR(2000),
 cattle_count INTEGER NOT NULL CHECK(cattle_count BETWEEN 1 AND 200),
 total_weight_kg NUMERIC NOT NULL CHECK(total_weight_kg>0), total_amount NUMERIC NOT NULL CHECK(total_amount>=0),
 confirmed_by UUID NOT NULL REFERENCES users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 UNIQUE(farm_id,id)
);
CREATE INDEX idx_sale_transactions_page ON sale_transactions(farm_id,created_at DESC,id);
CREATE INDEX idx_sale_transactions_business_date ON sale_transactions(farm_id,sold_at);

CREATE TABLE cattle_sale_items (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL, sale_transaction_id UUID NOT NULL, cattle_id UUID NOT NULL UNIQUE,
 cattle_code VARCHAR(80) NOT NULL, position INTEGER NOT NULL,
 actual_weight_kg NUMERIC NOT NULL CHECK(actual_weight_kg>0 AND actual_weight_kg<1000000000 AND scale(actual_weight_kg)<=3),
 price_per_kg NUMERIC NOT NULL CHECK(price_per_kg>0 AND price_per_kg<1000000000000000 AND scale(price_per_kg)<=2),
 amount NUMERIC GENERATED ALWAYS AS (round(actual_weight_kg*price_per_kg,2)) STORED,
 sale_plan_item_id UUID, plan_version BIGINT, note VARCHAR(2000),
 CHECK((sale_plan_item_id IS NULL)=(plan_version IS NULL)),
 FOREIGN KEY(farm_id,sale_transaction_id) REFERENCES sale_transactions(farm_id,id),
 FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id),
 FOREIGN KEY(farm_id,sale_plan_item_id,cattle_id) REFERENCES sale_plan_items(farm_id,id,cattle_id)
);
CREATE INDEX idx_sale_items_transaction ON cattle_sale_items(farm_id,sale_transaction_id,position);
CREATE INDEX idx_sale_items_plan ON cattle_sale_items(farm_id,sale_plan_item_id);

-- Storage boundary for 2A.3; no exit HTTP endpoint is introduced by this migration.
CREATE TABLE cattle_exit_records (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL, cattle_id UUID NOT NULL UNIQUE,
 exit_type VARCHAR(40) NOT NULL CHECK(length(trim(exit_type))>0), exited_at TIMESTAMP NOT NULL,
 reason VARCHAR(2000) NOT NULL CHECK(length(trim(reason))>0), note VARCHAR(2000),
 confirmed_by UUID NOT NULL REFERENCES users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id)
);
CREATE INDEX idx_cattle_exit_farm ON cattle_exit_records(farm_id,exited_at);

-- Protect mutual exclusion even across competing direct SQL writers. Same lock order as commands.
CREATE FUNCTION enforce_cattle_terminal_outcome() RETURNS trigger LANGUAGE plpgsql
SET search_path FROM CURRENT AS $$
DECLARE state VARCHAR(20); deleted TIMESTAMPTZ;
BEGIN
 IF TG_OP='UPDATE' THEN
   RAISE EXCEPTION 'Confirmed terminal records are immutable' USING ERRCODE='23514';
 END IF;
 UPDATE farms SET version=version WHERE id=NEW.farm_id;
 SELECT c.status,c.deleted_at INTO state,deleted FROM cattle c
 WHERE c.farm_id=NEW.farm_id AND c.id=NEW.cattle_id FOR UPDATE;
 IF state IS DISTINCT FROM 'ACTIVE' OR deleted IS NOT NULL THEN
   RAISE EXCEPTION 'Cattle is not eligible for a terminal outcome' USING ERRCODE='23514';
 END IF;
 IF EXISTS(SELECT 1 FROM cattle_sale_items WHERE cattle_id=NEW.cattle_id)
    OR EXISTS(SELECT 1 FROM cattle_exit_records WHERE cattle_id=NEW.cattle_id) THEN
   RAISE EXCEPTION 'Cattle already has a terminal outcome' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER cattle_sale_terminal_guard BEFORE INSERT OR UPDATE ON cattle_sale_items
FOR EACH ROW EXECUTE FUNCTION enforce_cattle_terminal_outcome();
CREATE TRIGGER cattle_exit_terminal_guard BEFORE INSERT OR UPDATE ON cattle_exit_records
FOR EACH ROW EXECUTE FUNCTION enforce_cattle_terminal_outcome();

CREATE TABLE sale_previews (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), created_by UUID NOT NULL REFERENCES users(id),
 payload JSONB NOT NULL, expires_at TIMESTAMPTZ NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 sale_transaction_id UUID UNIQUE,
 FOREIGN KEY(farm_id,sale_transaction_id) REFERENCES sale_transactions(farm_id,id)
);
CREATE INDEX idx_sale_previews_expiry ON sale_previews(expires_at) WHERE sale_transaction_id IS NULL;
