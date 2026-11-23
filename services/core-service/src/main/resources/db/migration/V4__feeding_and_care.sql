-- Additive operations slice. Never run manually against public during verification.
ALTER TABLE farm_memberships ADD CONSTRAINT uq_membership_farm_id UNIQUE(farm_id,id);
CREATE TABLE feed_types (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), name VARCHAR(150) NOT NULL CHECK(length(trim(name))>0),
 unit VARCHAR(40) NOT NULL CHECK(length(trim(unit))>0), kg_per_unit NUMERIC CHECK(kg_per_unit>0),
 reference_price NUMERIC NOT NULL CHECK(reference_price>=0), status VARCHAR(20) NOT NULL CHECK(status IN ('ACTIVE','INACTIVE')),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 UNIQUE(farm_id,id), UNIQUE(farm_id,name)
);
CREATE TABLE feeding_schedules (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), barn_id UUID, production_batch_id UUID, feed_type_id UUID NOT NULL,
 planned_quantity NUMERIC NOT NULL CHECK(planned_quantity>0), scheduled_time TIME NOT NULL, start_date DATE NOT NULL, end_date DATE,
 frequency VARCHAR(10) NOT NULL CHECK(frequency IN ('ONCE','DAILY')), assigned_membership_id UUID,
 status VARCHAR(20) NOT NULL CHECK(status IN ('PLANNED','IN_PROGRESS','COMPLETED','CANCELLED')),
 created_by UUID NOT NULL REFERENCES users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 CHECK((barn_id IS NOT NULL)<>(production_batch_id IS NOT NULL)), CHECK(end_date IS NULL OR end_date>=start_date),
 CHECK(frequency<>'ONCE' OR (end_date IS NOT NULL AND end_date=start_date)), UNIQUE(farm_id,id),
 FOREIGN KEY(farm_id,barn_id) REFERENCES barns(farm_id,id), FOREIGN KEY(farm_id,production_batch_id) REFERENCES production_batches(farm_id,id),
 FOREIGN KEY(farm_id,feed_type_id) REFERENCES feed_types(farm_id,id), FOREIGN KEY(farm_id,assigned_membership_id) REFERENCES farm_memberships(farm_id,id)
);
CREATE TABLE daily_feed_logs (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), barn_id UUID, production_batch_id UUID, feed_type_id UUID NOT NULL,
 schedule_id UUID, occurrence_at TIMESTAMP, fed_at TIMESTAMP NOT NULL, quantity NUMERIC NOT NULL CHECK(quantity>0),
 unit VARCHAR(40) NOT NULL, unit_price NUMERIC NOT NULL CHECK(unit_price>=0), quantity_kg NUMERIC CHECK(quantity_kg>0),
 cost_amount NUMERIC NOT NULL CHECK(cost_amount>=0), note VARCHAR(2000), status VARCHAR(10) NOT NULL CHECK(status IN ('ACTIVE','VOIDED')),
 void_reason VARCHAR(1000), voided_by UUID REFERENCES users(id), voided_at TIMESTAMPTZ,
 created_by UUID NOT NULL REFERENCES users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 CHECK((barn_id IS NOT NULL)<>(production_batch_id IS NOT NULL)), CHECK((schedule_id IS NULL)=(occurrence_at IS NULL)),
 CHECK(status<>'VOIDED' OR (length(trim(void_reason))>0 AND voided_by IS NOT NULL AND voided_at IS NOT NULL)),
 UNIQUE(farm_id,id), FOREIGN KEY(farm_id,barn_id) REFERENCES barns(farm_id,id),
 FOREIGN KEY(farm_id,production_batch_id) REFERENCES production_batches(farm_id,id), FOREIGN KEY(farm_id,feed_type_id) REFERENCES feed_types(farm_id,id),
 FOREIGN KEY(farm_id,schedule_id) REFERENCES feeding_schedules(farm_id,id)
);
CREATE UNIQUE INDEX uq_active_feed_occurrence ON daily_feed_logs(farm_id,schedule_id,occurrence_at) WHERE status='ACTIVE';
CREATE TABLE care_schedules (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), barn_id UUID, cattle_id UUID,
 task_content VARCHAR(2000) NOT NULL CHECK(length(trim(task_content))>0), scheduled_at TIMESTAMP NOT NULL,
 priority VARCHAR(10) NOT NULL CHECK(priority IN ('LOW','NORMAL','HIGH','URGENT')), assigned_membership_id UUID,
 status VARCHAR(20) NOT NULL CHECK(status IN ('PLANNED','IN_PROGRESS','COMPLETED','CANCELLED')),
 created_by UUID NOT NULL REFERENCES users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 CHECK((barn_id IS NOT NULL)<>(cattle_id IS NOT NULL)), UNIQUE(farm_id,id),
 FOREIGN KEY(farm_id,barn_id) REFERENCES barns(farm_id,id), FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id),
 FOREIGN KEY(farm_id,assigned_membership_id) REFERENCES farm_memberships(farm_id,id)
);
CREATE TABLE care_records (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), barn_id UUID, cattle_id UUID, schedule_id UUID,
 performed_at TIMESTAMP NOT NULL, content VARCHAR(2000) NOT NULL CHECK(length(trim(content))>0),
 result VARCHAR(2000) NOT NULL CHECK(length(trim(result))>0), note VARCHAR(2000),
 created_by UUID NOT NULL REFERENCES users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 CHECK((barn_id IS NOT NULL)<>(cattle_id IS NOT NULL)), UNIQUE(farm_id,id), UNIQUE(farm_id,schedule_id),
 FOREIGN KEY(farm_id,barn_id) REFERENCES barns(farm_id,id), FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id),
 FOREIGN KEY(farm_id,schedule_id) REFERENCES care_schedules(farm_id,id)
);
CREATE TABLE work_tasks (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), feeding_schedule_id UUID, care_schedule_id UUID,
 scheduled_at TIMESTAMP NOT NULL, assigned_membership_id UUID NOT NULL,
 status VARCHAR(20) NOT NULL CHECK(status IN ('PLANNED','COMPLETED','CANCELLED')),
 created_by UUID NOT NULL REFERENCES users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 CHECK((feeding_schedule_id IS NOT NULL)<>(care_schedule_id IS NOT NULL)), UNIQUE(farm_id,id),
 UNIQUE(farm_id,feeding_schedule_id,scheduled_at), UNIQUE(farm_id,care_schedule_id,scheduled_at),
 FOREIGN KEY(farm_id,feeding_schedule_id) REFERENCES feeding_schedules(farm_id,id), FOREIGN KEY(farm_id,care_schedule_id) REFERENCES care_schedules(farm_id,id),
 FOREIGN KEY(farm_id,assigned_membership_id) REFERENCES farm_memberships(farm_id,id)
);
CREATE TABLE operations_audit_logs (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), actor_id UUID NOT NULL REFERENCES users(id),
 action VARCHAR(40) NOT NULL, source_type VARCHAR(40) NOT NULL, source_id UUID NOT NULL,
 detail VARCHAR(2000), created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_feed_scope ON daily_feed_logs(farm_id,barn_id,production_batch_id);
CREATE INDEX idx_care_scope ON care_records(farm_id,cattle_id,barn_id);
CREATE INDEX idx_care_schedule_scope ON care_schedules(farm_id,cattle_id,barn_id);
CREATE INDEX idx_work_assignee ON work_tasks(farm_id,assigned_membership_id,scheduled_at);
CREATE INDEX idx_operations_audit_source ON operations_audit_logs(farm_id,source_type,source_id,created_at);
