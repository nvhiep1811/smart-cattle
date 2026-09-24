-- Additive Task2. Verification uses isolated schemas, never manually run against public.
CREATE TABLE medications (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), name VARCHAR(150) NOT NULL CHECK(length(trim(name))>0),
 dosage_form VARCHAR(100) NOT NULL CHECK(length(trim(dosage_form))>0), unit VARCHAR(40) NOT NULL CHECK(length(trim(unit))>0),
 basic_instructions VARCHAR(2000) NOT NULL, withdrawal_period_days INTEGER NOT NULL CHECK(withdrawal_period_days>=0),
 reference_price NUMERIC NOT NULL CHECK(reference_price>=0), status VARCHAR(20) NOT NULL CHECK(status IN ('ACTIVE','INACTIVE')),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(), UNIQUE(farm_id,id)
);
CREATE TABLE health_records (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), cattle_id UUID NOT NULL, observed_at TIMESTAMP NOT NULL,
 symptoms VARCHAR(2000) NOT NULL CHECK(length(trim(symptoms))>0), temperature NUMERIC,
 severity VARCHAR(20) NOT NULL CHECK(severity IN ('MILD','MODERATE','SEVERE')), follow_up VARCHAR(2000), note VARCHAR(2000),
 created_by UUID NOT NULL REFERENCES users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 UNIQUE(farm_id,id), UNIQUE(farm_id,id,cattle_id), FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id)
);
CREATE TABLE treatment_records (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), cattle_id UUID NOT NULL, health_record_id UUID, medication_id UUID,
 condition_description VARCHAR(2000) NOT NULL CHECK(length(trim(condition_description))>0), dosage VARCHAR(2000) NOT NULL CHECK(length(trim(dosage))>0),
 started_at TIMESTAMP NOT NULL, ended_at TIMESTAMP, result VARCHAR(2000), quantity_used NUMERIC CHECK(quantity_used>0),
 unit_price NUMERIC CHECK(unit_price>=0), cost_amount NUMERIC CHECK(cost_amount>=0),
 medication_name VARCHAR(150), medication_unit VARCHAR(40), dosage_form VARCHAR(100), basic_instructions VARCHAR(2000), withdrawal_period_days INTEGER,
 created_by UUID NOT NULL REFERENCES users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 CHECK(ended_at IS NULL OR ended_at>=started_at),
 CHECK((medication_id IS NULL AND quantity_used IS NULL AND unit_price IS NULL AND cost_amount IS NULL)
    OR (medication_id IS NOT NULL AND quantity_used IS NOT NULL AND unit_price IS NOT NULL AND cost_amount=round(quantity_used*unit_price,2))),
 UNIQUE(farm_id,id), FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id),
 FOREIGN KEY(farm_id,health_record_id,cattle_id) REFERENCES health_records(farm_id,id,cattle_id),
 FOREIGN KEY(farm_id,medication_id) REFERENCES medications(farm_id,id)
);
CREATE TABLE vaccination_schedules (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), target_scope VARCHAR(10) NOT NULL CHECK(target_scope IN ('FARM','BARN','CATTLE')),
 barn_id UUID, vaccine_name VARCHAR(150) NOT NULL CHECK(length(trim(vaccine_name))>0), prevented_disease VARCHAR(200) NOT NULL CHECK(length(trim(prevented_disease))>0),
 planned_dosage VARCHAR(500) NOT NULL CHECK(length(trim(planned_dosage))>0), scheduled_date DATE NOT NULL, assigned_membership_id UUID,
 status VARCHAR(20) NOT NULL CHECK(status IN ('PLANNED','IN_PROGRESS','COMPLETED','CANCELLED')),
 created_by UUID NOT NULL REFERENCES users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 CHECK((target_scope='BARN')=(barn_id IS NOT NULL)), UNIQUE(farm_id,id),
 FOREIGN KEY(farm_id,barn_id) REFERENCES barns(farm_id,id), FOREIGN KEY(farm_id,assigned_membership_id) REFERENCES farm_memberships(farm_id,id)
);
CREATE TABLE vaccination_targets (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), schedule_id UUID NOT NULL, cattle_id UUID NOT NULL,
 selected BOOLEAN NOT NULL DEFAULT true,
 status VARCHAR(20) NOT NULL CHECK(status IN ('PENDING','POSTPONED','SKIPPED','COMPLETED')), reason VARCHAR(2000),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 CHECK(status NOT IN ('POSTPONED','SKIPPED') OR (reason IS NOT NULL AND length(trim(reason))>0)),
 UNIQUE(farm_id,id), UNIQUE(farm_id,schedule_id,cattle_id), UNIQUE(farm_id,schedule_id,id,cattle_id),
 FOREIGN KEY(farm_id,schedule_id) REFERENCES vaccination_schedules(farm_id,id), FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id)
);
CREATE TABLE vaccination_records (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), cattle_id UUID NOT NULL, schedule_id UUID, target_id UUID,
 vaccine_name VARCHAR(150) NOT NULL CHECK(length(trim(vaccine_name))>0), dosage VARCHAR(500) NOT NULL CHECK(length(trim(dosage))>0),
 vaccinated_at TIMESTAMP NOT NULL, vaccine_lot VARCHAR(200), reaction VARCHAR(2000), note VARCHAR(2000),
 created_by UUID NOT NULL REFERENCES users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 CHECK((schedule_id IS NULL)=(target_id IS NULL)), UNIQUE(farm_id,id), UNIQUE(farm_id,target_id),
 FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id), FOREIGN KEY(farm_id,schedule_id) REFERENCES vaccination_schedules(farm_id,id),
 FOREIGN KEY(farm_id,schedule_id,target_id,cattle_id) REFERENCES vaccination_targets(farm_id,schedule_id,id,cattle_id)
);
ALTER TABLE work_tasks ADD COLUMN vaccination_schedule_id UUID;
ALTER TABLE work_tasks DROP CONSTRAINT work_tasks_check;
ALTER TABLE work_tasks ADD CONSTRAINT ck_work_exact_source CHECK(num_nonnulls(feeding_schedule_id,care_schedule_id,vaccination_schedule_id)=1);
ALTER TABLE work_tasks ADD CONSTRAINT fk_work_vaccination FOREIGN KEY(farm_id,vaccination_schedule_id) REFERENCES vaccination_schedules(farm_id,id);
ALTER TABLE work_tasks ADD CONSTRAINT uq_work_vaccination UNIQUE(farm_id,vaccination_schedule_id);
CREATE INDEX idx_health_cattle ON health_records(farm_id,cattle_id);
CREATE INDEX idx_treatment_cattle ON treatment_records(farm_id,cattle_id);
CREATE INDEX idx_vaccination_cattle ON vaccination_records(farm_id,cattle_id);
CREATE INDEX idx_vaccination_target_cattle ON vaccination_targets(farm_id,cattle_id);
CREATE INDEX idx_vaccination_targets_page ON vaccination_targets(farm_id,schedule_id,created_at,id);
CREATE INDEX idx_vaccination_assignee ON vaccination_schedules(farm_id,assigned_membership_id,created_at,id);
