-- Additive Phase1C. All tenant references are enforced by composite foreign keys.
CREATE TABLE barns (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id),
 name VARCHAR(150) NOT NULL CHECK (length(trim(name)) > 0),
 capacity INTEGER NOT NULL CHECK (capacity >= 0),
 status VARCHAR(20) NOT NULL CHECK (status IN ('ACTIVE','INACTIVE')), description VARCHAR(1000),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 UNIQUE(farm_id,id), UNIQUE(farm_id,name)
);
CREATE TABLE production_batches (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), name VARCHAR(150) NOT NULL CHECK (length(trim(name)) > 0),
 start_date DATE NOT NULL, expected_end_date DATE,
 status VARCHAR(20) NOT NULL CHECK(status IN ('ACTIVE','COMPLETED')), note VARCHAR(1000),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 CHECK(expected_end_date IS NULL OR expected_end_date >= start_date), UNIQUE(farm_id,id), UNIQUE(farm_id,name)
);
CREATE TABLE cattle (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), code VARCHAR(80) NOT NULL CHECK(length(trim(code)) > 0),
 breed VARCHAR(100) NOT NULL CHECK(length(trim(breed)) > 0), sex VARCHAR(10) NOT NULL CHECK(sex IN ('MALE','FEMALE')),
 birth_date DATE, estimated_age_months INTEGER CHECK(estimated_age_months >= 0),
 status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK(status IN ('ACTIVE','SOLD','EXITED')),
 barn_id UUID, production_batch_id UUID, note VARCHAR(1000), deleted_at TIMESTAMPTZ,
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 CHECK ((birth_date IS NOT NULL) <> (estimated_age_months IS NOT NULL)),
 UNIQUE(farm_id,id), UNIQUE(farm_id,code),
 FOREIGN KEY(farm_id,barn_id) REFERENCES barns(farm_id,id),
 FOREIGN KEY(farm_id,production_batch_id) REFERENCES production_batches(farm_id,id)
);
CREATE INDEX idx_cattle_barn ON cattle(farm_id,barn_id,status) WHERE deleted_at IS NULL;
CREATE INDEX idx_cattle_batch ON cattle(farm_id,production_batch_id,status) WHERE deleted_at IS NULL;
CREATE INDEX idx_cattle_list ON cattle(farm_id,created_at,id);
CREATE TABLE cattle_intake_records (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL, cattle_id UUID NOT NULL,
 source VARCHAR(200) NOT NULL CHECK(length(trim(source)) > 0), entry_date DATE NOT NULL,
 purchase_price NUMERIC(19,2) NOT NULL CHECK(purchase_price >= 0),
 initial_weight_kg NUMERIC(12,3) NOT NULL CHECK(initial_weight_kg > 0),
 initial_health_status VARCHAR(100) NOT NULL CHECK(length(trim(initial_health_status)) > 0),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), created_by UUID NOT NULL REFERENCES users(id),
 UNIQUE(farm_id,cattle_id), FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id)
);
-- Deferred reciprocal FK makes cattle without intake impossible at transaction commit.
ALTER TABLE cattle ADD CONSTRAINT fk_cattle_required_intake FOREIGN KEY(farm_id,id)
 REFERENCES cattle_intake_records(farm_id,cattle_id) DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE cattle_movement_records (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL, cattle_id UUID NOT NULL, from_barn_id UUID, to_barn_id UUID NOT NULL,
 moved_at TIMESTAMP NOT NULL, reason VARCHAR(1000) NOT NULL CHECK(length(trim(reason)) > 0),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), created_by UUID NOT NULL REFERENCES users(id),
 FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id),
 FOREIGN KEY(farm_id,from_barn_id) REFERENCES barns(farm_id,id),
 FOREIGN KEY(farm_id,to_barn_id) REFERENCES barns(farm_id,id),
 CHECK(from_barn_id IS DISTINCT FROM to_barn_id)
);
CREATE INDEX idx_movement_cattle ON cattle_movement_records(farm_id,cattle_id,moved_at,id);
CREATE INDEX idx_movement_from ON cattle_movement_records(farm_id,from_barn_id);
CREATE INDEX idx_movement_to ON cattle_movement_records(farm_id,to_barn_id);
CREATE TABLE growth_records (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL, cattle_id UUID NOT NULL, measured_at TIMESTAMP NOT NULL,
 weight_kg NUMERIC(12,3) NOT NULL CHECK(weight_kg > 0), note VARCHAR(1000),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), created_by UUID NOT NULL REFERENCES users(id),
 UNIQUE(farm_id,cattle_id,measured_at), FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id)
);
CREATE TABLE cattle_audit_logs (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL, cattle_id UUID NOT NULL, actor_id UUID NOT NULL REFERENCES users(id),
 action VARCHAR(30) NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id)
);
CREATE INDEX idx_cattle_audit ON cattle_audit_logs(farm_id,cattle_id,created_at,id);
CREATE TABLE cattle_command_receipts (
 farm_id UUID NOT NULL REFERENCES farms(id), user_id UUID NOT NULL REFERENCES users(id),
 method VARCHAR(10) NOT NULL, route VARCHAR(200) NOT NULL, command_key VARCHAR(128) NOT NULL,
 request_hash VARCHAR(64) NOT NULL, response JSONB NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 PRIMARY KEY(farm_id,user_id,method,route,command_key)
);
