-- Expense slice only. Membership/FCR follows in a separate additive migration.
CREATE TABLE expense_records (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id),
 barn_id UUID, cattle_id UUID, production_batch_id UUID,
 category VARCHAR(80) NOT NULL CHECK(length(trim(category))>0),
 amount NUMERIC NOT NULL CHECK(amount>=0), incurred_date DATE NOT NULL,
 description VARCHAR(2000) NOT NULL CHECK(length(trim(description))>0),
 feed_type_id UUID, medication_id UUID, work_task_id UUID,
 created_by UUID NOT NULL REFERENCES users(id),
 source_type VARCHAR(20), source_id UUID,
 status VARCHAR(10) NOT NULL CHECK(status IN ('ACTIVE','VOID')),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 void_reason VARCHAR(1000), voided_by UUID REFERENCES users(id), voided_at TIMESTAMPTZ,
 CHECK(num_nonnulls(barn_id,cattle_id,production_batch_id)<=1),
 CHECK((source_type IS NULL)=(source_id IS NULL)),
 CHECK(source_type IS NULL OR source_type IN ('INTAKE','FEED','TREATMENT')),
 CHECK(status<>'VOID' OR (void_reason IS NOT NULL AND length(trim(void_reason))>0 AND voided_by IS NOT NULL AND voided_at IS NOT NULL)),
 UNIQUE(farm_id,id), UNIQUE(farm_id,source_type,source_id),
 FOREIGN KEY(farm_id,barn_id) REFERENCES barns(farm_id,id),
 FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id),
 FOREIGN KEY(farm_id,production_batch_id) REFERENCES production_batches(farm_id,id),
 FOREIGN KEY(farm_id,feed_type_id) REFERENCES feed_types(farm_id,id),
 FOREIGN KEY(farm_id,medication_id) REFERENCES medications(farm_id,id),
 FOREIGN KEY(farm_id,work_task_id) REFERENCES work_tasks(farm_id,id)
);
CREATE INDEX idx_expense_page ON expense_records(farm_id,created_at,id);
CREATE INDEX idx_expense_cattle ON expense_records(farm_id,cattle_id);
CREATE INDEX idx_expense_task ON expense_records(farm_id,work_task_id);
CREATE INDEX idx_expense_creator ON expense_records(farm_id,created_by);
CREATE INDEX idx_expense_total ON expense_records(farm_id,incurred_date) WHERE status='ACTIVE';

-- Frozen historical snapshots only: no joins to current catalog prices and no invented costs.
-- Only newly inserted sources get a migration audit entry. Source uniqueness makes each insert idempotent.
WITH inserted AS (
 INSERT INTO expense_records(id,farm_id,cattle_id,category,amount,incurred_date,description,created_by,
     source_type,source_id,status,created_at,updated_at)
 SELECT gen_random_uuid(),i.farm_id,i.cattle_id,'INTAKE',i.purchase_price,i.entry_date,'Cattle intake',i.created_by,
     'INTAKE',i.id,'ACTIVE',i.created_at,i.created_at
 FROM cattle_intake_records i JOIN cattle c ON c.farm_id=i.farm_id AND c.id=i.cattle_id
 WHERE c.deleted_at IS NULL
 ON CONFLICT(farm_id,source_type,source_id) DO NOTHING
 RETURNING id,farm_id,created_by
)
INSERT INTO operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail)
SELECT gen_random_uuid(),farm_id,created_by,'BACKFILL','EXPENSE',id,'V7: frozen intake purchase price' FROM inserted;

WITH inserted AS (
 INSERT INTO expense_records(id,farm_id,barn_id,production_batch_id,category,amount,incurred_date,description,
     feed_type_id,created_by,source_type,source_id,status,created_at,updated_at,void_reason,voided_by,voided_at)
 SELECT gen_random_uuid(),f.farm_id,f.barn_id,f.production_batch_id,'FEED',f.cost_amount,f.fed_at::date,'Recorded feed cost',
     f.feed_type_id,f.created_by,'FEED',f.id,CASE WHEN f.status='VOIDED' THEN 'VOID' ELSE 'ACTIVE' END,
     f.created_at,COALESCE(f.voided_at,f.created_at),f.void_reason,f.voided_by,f.voided_at
 FROM daily_feed_logs f
 ON CONFLICT(farm_id,source_type,source_id) DO NOTHING
 RETURNING id,farm_id,created_by
)
INSERT INTO operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail)
SELECT gen_random_uuid(),farm_id,created_by,'BACKFILL','EXPENSE',id,'V7: frozen feed cost and void status' FROM inserted;

WITH inserted AS (
 INSERT INTO expense_records(id,farm_id,cattle_id,category,amount,incurred_date,description,medication_id,created_by,
     source_type,source_id,status,created_at,updated_at)
 SELECT gen_random_uuid(),t.farm_id,t.cattle_id,'TREATMENT',t.cost_amount,t.started_at::date,'Recorded treatment cost',t.medication_id,t.created_by,
     'TREATMENT',t.id,'ACTIVE',t.created_at,t.created_at
 FROM treatment_records t WHERE t.cost_amount IS NOT NULL
 ON CONFLICT(farm_id,source_type,source_id) DO NOTHING
 RETURNING id,farm_id,created_by
)
INSERT INTO operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail)
SELECT gen_random_uuid(),farm_id,created_by,'BACKFILL','EXPENSE',id,'V7: frozen treatment cost; no cost fabricated for non-medication records' FROM inserted;
