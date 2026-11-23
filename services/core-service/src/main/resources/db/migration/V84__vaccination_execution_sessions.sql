-- Additive verification only: no clinical backfill, dose inference or automatic VERIFIED.
CREATE TABLE vaccination_verification_activation (
 singleton BOOLEAN PRIMARY KEY DEFAULT true CHECK(singleton),
 activated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
INSERT INTO vaccination_verification_activation(singleton) VALUES (true);

CREATE TABLE vaccination_execution_sessions (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), schedule_id UUID,
 assigned_membership_id UUID, product_code VARCHAR(100) NOT NULL CHECK(length(trim(product_code))>0),
 vaccine_name VARCHAR(150) NOT NULL CHECK(length(trim(vaccine_name))>0),
 dose_definition VARCHAR(500) NOT NULL CHECK(length(trim(dose_definition))>0),
 evidence_mode VARCHAR(24) NOT NULL DEFAULT 'BASIC' CHECK(evidence_mode IN ('BASIC','PHOTO','DUAL_CONFIRMATION')),
 sample_percent INTEGER NOT NULL DEFAULT 10 CHECK(sample_percent BETWEEN 1 AND 100),
 status VARCHAR(20) NOT NULL DEFAULT 'DRAFT' CHECK(status IN ('DRAFT','OPEN','SUBMITTED','UNDER_REVIEW','ACCEPTED','DISPUTED','CANCELLED')),
 version BIGINT NOT NULL DEFAULT 1 CHECK(version>=1),
 created_by UUID NOT NULL REFERENCES users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), opened_at TIMESTAMPTZ,
 UNIQUE(farm_id,id),
 FOREIGN KEY(farm_id,schedule_id) REFERENCES vaccination_schedules(farm_id,id),
 FOREIGN KEY(farm_id,assigned_membership_id) REFERENCES farm_memberships(farm_id,id)
);
CREATE INDEX idx_vaccination_execution_list ON vaccination_execution_sessions(farm_id,created_at,id);
CREATE INDEX idx_vaccination_execution_assignee ON vaccination_execution_sessions(farm_id,assigned_membership_id,created_at,id);
ALTER TABLE vaccination_records ADD COLUMN execution_session_id UUID;
ALTER TABLE vaccination_records ADD CONSTRAINT fk_vaccination_record_execution
 FOREIGN KEY(farm_id,execution_session_id) REFERENCES vaccination_execution_sessions(farm_id,id);
ALTER TABLE vaccination_records ADD CONSTRAINT uq_vaccination_record_execution UNIQUE(farm_id,id,execution_session_id);

CREATE TABLE vaccination_execution_record_links (
 farm_id UUID NOT NULL, session_id UUID NOT NULL, record_id UUID PRIMARY KEY,
 association_kind VARCHAR(10) NOT NULL CHECK(association_kind IN ('CURRENT','LATE')),
 recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 UNIQUE(farm_id,session_id,record_id),
 FOREIGN KEY(farm_id,session_id) REFERENCES vaccination_execution_sessions(farm_id,id),
 FOREIGN KEY(farm_id,record_id,session_id) REFERENCES vaccination_records(farm_id,id,execution_session_id)
);
CREATE TABLE vaccination_execution_events (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL, session_id UUID NOT NULL,
 actor_id UUID NOT NULL REFERENCES users(id), session_version BIGINT NOT NULL CHECK(session_version>=1),
 event_type VARCHAR(40) NOT NULL, record_id UUID, reason VARCHAR(2000),
 recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 UNIQUE(farm_id,session_id,session_version,event_type),
 FOREIGN KEY(farm_id,session_id) REFERENCES vaccination_execution_sessions(farm_id,id),
 FOREIGN KEY(farm_id,record_id) REFERENCES vaccination_records(farm_id,id)
);
