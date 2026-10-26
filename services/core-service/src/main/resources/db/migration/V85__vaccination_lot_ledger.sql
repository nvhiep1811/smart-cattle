CREATE TABLE vaccine_lots (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id),
 product_code VARCHAR(100) NOT NULL CHECK(length(trim(product_code))>0),
 lot_number VARCHAR(100) NOT NULL CHECK(length(trim(lot_number))>0), expiry_date DATE NOT NULL,
 unit VARCHAR(4) NOT NULL CHECK(unit IN ('ML','DOSE')),
 label_dose_reference VARCHAR(500) NOT NULL CHECK(length(trim(label_dose_reference))>0),
 opened_at TIMESTAMP, mixed_at TIMESTAMP,
 created_by UUID NOT NULL REFERENCES users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 UNIQUE(farm_id,id), UNIQUE(farm_id,product_code,lot_number)
);
CREATE INDEX idx_vaccine_lots_list ON vaccine_lots(farm_id,created_at,id);
-- First ISSUE freezes metadata for this session; later catalog changes are not evidence changes.
CREATE TABLE vaccine_session_lots (
 farm_id UUID NOT NULL, session_id UUID NOT NULL, lot_id UUID NOT NULL,
 product_code VARCHAR(100) NOT NULL, lot_number VARCHAR(100) NOT NULL, expiry_date DATE NOT NULL,
 unit VARCHAR(4) NOT NULL CHECK(unit IN ('ML','DOSE')), label_dose_reference VARCHAR(500) NOT NULL,
 dose_definition VARCHAR(500) NOT NULL, opened_at TIMESTAMP, mixed_at TIMESTAMP,
 recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(farm_id,session_id,lot_id),
 FOREIGN KEY(farm_id,session_id) REFERENCES vaccination_execution_sessions(farm_id,id),
 FOREIGN KEY(farm_id,lot_id) REFERENCES vaccine_lots(farm_id,id)
);
CREATE TABLE vaccine_material_movements (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL, session_id UUID NOT NULL, lot_id UUID NOT NULL,
 kind VARCHAR(16) NOT NULL CHECK(kind IN ('ISSUE','RETURN_USABLE','DISCARD','WASTE','COMPENSATION')),
 quantity NUMERIC(18,6) NOT NULL CHECK(quantity>0), occurred_at TIMESTAMP NOT NULL,
 reason VARCHAR(2000), compensates_id UUID, actor_id UUID NOT NULL REFERENCES users(id),
 session_version BIGINT NOT NULL CHECK(session_version>0), recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 CHECK((kind='COMPENSATION')=(compensates_id IS NOT NULL)),
 CHECK(kind NOT IN ('DISCARD','WASTE','COMPENSATION') OR length(trim(reason))>0 AND reason IS NOT NULL),
 UNIQUE(farm_id,session_id,lot_id,id), UNIQUE(farm_id,session_id,id),
 FOREIGN KEY(farm_id,session_id,lot_id) REFERENCES vaccine_session_lots(farm_id,session_id,lot_id),
 FOREIGN KEY(farm_id,session_id,lot_id,compensates_id) REFERENCES vaccine_material_movements(farm_id,session_id,lot_id,id)
);
CREATE INDEX idx_vaccine_movement_list ON vaccine_material_movements(farm_id,session_id,session_version,id);
CREATE INDEX idx_vaccine_movement_compensation ON vaccine_material_movements(compensates_id) WHERE compensates_id IS NOT NULL;
CREATE TABLE vaccine_record_allocations (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL, session_id UUID NOT NULL, record_id UUID NOT NULL, lot_id UUID NOT NULL,
 quantity NUMERIC(18,6) NOT NULL CHECK(quantity>0), direction SMALLINT NOT NULL CHECK(direction IN (-1,1)),
 reverses_id UUID, reason VARCHAR(2000), actor_id UUID NOT NULL REFERENCES users(id),
 session_version BIGINT NOT NULL CHECK(session_version>0), recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 CHECK((direction=-1)=(reverses_id IS NOT NULL)), UNIQUE(reverses_id),
 UNIQUE(farm_id,session_id,record_id,lot_id,id),
 FOREIGN KEY(farm_id,session_id,record_id) REFERENCES vaccination_execution_record_links(farm_id,session_id,record_id),
 FOREIGN KEY(farm_id,session_id,lot_id) REFERENCES vaccine_session_lots(farm_id,session_id,lot_id),
 FOREIGN KEY(farm_id,session_id,record_id,lot_id,reverses_id) REFERENCES vaccine_record_allocations(farm_id,session_id,record_id,lot_id,id)
);
CREATE INDEX idx_vaccine_allocation_record ON vaccine_record_allocations(farm_id,session_id,record_id);
CREATE TABLE vaccine_material_confirmations (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL, session_id UUID NOT NULL, movement_id UUID NOT NULL,
 actor_id UUID NOT NULL REFERENCES users(id), reason VARCHAR(2000) NOT NULL CHECK(length(trim(reason))>0),
 session_version BIGINT NOT NULL CHECK(session_version>0), recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 UNIQUE(movement_id), FOREIGN KEY(farm_id,session_id,movement_id) REFERENCES vaccine_material_movements(farm_id,session_id,id)
);
