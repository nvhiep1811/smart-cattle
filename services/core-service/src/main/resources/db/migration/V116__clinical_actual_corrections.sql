ALTER TABLE care_records ADD COLUMN record_status VARCHAR(8) NOT NULL DEFAULT 'ACTIVE' CHECK(record_status IN ('ACTIVE','VOIDED'));
ALTER TABLE care_records ADD COLUMN record_version BIGINT NOT NULL DEFAULT 0 CHECK(record_version>=0);
ALTER TABLE care_records ADD COLUMN updated_at TIMESTAMPTZ;
UPDATE care_records SET updated_at=created_at;
ALTER TABLE care_records ALTER COLUMN updated_at SET DEFAULT clock_timestamp();
ALTER TABLE care_records ALTER COLUMN updated_at SET NOT NULL;
ALTER TABLE health_records ADD COLUMN record_status VARCHAR(8) NOT NULL DEFAULT 'ACTIVE' CHECK(record_status IN ('ACTIVE','VOIDED'));
ALTER TABLE health_records ADD COLUMN record_version BIGINT NOT NULL DEFAULT 0 CHECK(record_version>=0);
ALTER TABLE health_records ADD COLUMN updated_at TIMESTAMPTZ;
UPDATE health_records SET updated_at=created_at;
ALTER TABLE health_records ALTER COLUMN updated_at SET DEFAULT clock_timestamp();
ALTER TABLE health_records ALTER COLUMN updated_at SET NOT NULL;
ALTER TABLE vaccination_records ADD COLUMN record_status VARCHAR(8) NOT NULL DEFAULT 'ACTIVE' CHECK(record_status IN ('ACTIVE','VOIDED'));
ALTER TABLE vaccination_records ADD COLUMN record_version BIGINT NOT NULL DEFAULT 0 CHECK(record_version>=0);
ALTER TABLE vaccination_records ADD COLUMN updated_at TIMESTAMPTZ;
UPDATE vaccination_records SET updated_at=created_at;
ALTER TABLE vaccination_records ALTER COLUMN updated_at SET DEFAULT clock_timestamp();
ALTER TABLE vaccination_records ALTER COLUMN updated_at SET NOT NULL;

-- Keep the voided row and all evidence; allow a distinct, explicitly recorded replacement.
ALTER TABLE care_records DROP CONSTRAINT care_records_farm_id_schedule_id_key;
CREATE UNIQUE INDEX uq_active_care_actual ON care_records(farm_id,schedule_id) WHERE record_status='ACTIVE';
ALTER TABLE vaccination_records DROP CONSTRAINT vaccination_records_farm_id_target_id_key;
CREATE UNIQUE INDEX uq_active_vaccination_actual ON vaccination_records(farm_id,target_id) WHERE record_status='ACTIVE';

CREATE INDEX idx_agent_conversations_discovery ON agent_conversations(farm_id,created_by,updated_at DESC,id DESC);
CREATE INDEX idx_subscription_orders_discovery ON subscription_orders(farm_id,created_at DESC,id DESC);
