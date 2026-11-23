CREATE TABLE vaccination_review_cohorts (
 farm_id UUID NOT NULL, session_id UUID NOT NULL, cohort_version BIGINT NOT NULL CHECK(cohort_version>0),
 product_code VARCHAR(100) NOT NULL, dose_definition VARCHAR(500) NOT NULL,
 evidence_mode VARCHAR(24) NOT NULL CHECK(evidence_mode IN ('BASIC','PHOTO','DUAL_CONFIRMATION')),
 sample_percent INTEGER NOT NULL CHECK(sample_percent BETWEEN 1 AND 100),
 material_snapshot JSONB NOT NULL CHECK(jsonb_typeof(material_snapshot)='array'),
 created_by UUID NOT NULL REFERENCES users(id), recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(farm_id,session_id,cohort_version),
 FOREIGN KEY(farm_id,session_id) REFERENCES vaccination_execution_sessions(farm_id,id)
);
CREATE TABLE vaccination_review_cohort_records (
 farm_id UUID NOT NULL, session_id UUID NOT NULL, cohort_version BIGINT NOT NULL,
 record_id UUID NOT NULL, cattle_id UUID NOT NULL, performed_by UUID NOT NULL REFERENCES users(id),
 review_required BOOLEAN NOT NULL, allocations JSONB NOT NULL CHECK(jsonb_typeof(allocations)='array' AND jsonb_array_length(allocations)>0),
 recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(farm_id,session_id,cohort_version,record_id),
 FOREIGN KEY(farm_id,session_id,cohort_version) REFERENCES vaccination_review_cohorts(farm_id,session_id,cohort_version),
 FOREIGN KEY(farm_id,session_id,record_id) REFERENCES vaccination_execution_record_links(farm_id,session_id,record_id),
 FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id)
);
CREATE TABLE vaccination_review_samples (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL, session_id UUID NOT NULL, cohort_version BIGINT NOT NULL,
 record_id UUID NOT NULL, cattle_id UUID NOT NULL, recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 UNIQUE(farm_id,session_id,cohort_version,record_id),
 FOREIGN KEY(farm_id,session_id,cohort_version,record_id) REFERENCES vaccination_review_cohort_records(farm_id,session_id,cohort_version,record_id),
 FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id)
);
