-- Keep the review input lineage: an unchanged record retains its independent review across amendments.
ALTER TABLE vaccination_review_cohort_records ADD COLUMN review_input_version BIGINT;
UPDATE vaccination_review_cohort_records SET review_input_version=cohort_version;
ALTER TABLE vaccination_review_cohort_records ALTER COLUMN review_input_version SET NOT NULL;
ALTER TABLE vaccination_review_cohort_records ADD CONSTRAINT chk_review_input_version
 CHECK(review_input_version>0 AND review_input_version<=cohort_version);
CREATE TABLE vaccination_review_decisions (
 id UUID PRIMARY KEY,farm_id UUID NOT NULL,session_id UUID NOT NULL,cohort_version BIGINT NOT NULL,
 record_id UUID NOT NULL,review_input_version BIGINT NOT NULL,session_version BIGINT NOT NULL CHECK(session_version>0),
 reviewer_id UUID NOT NULL REFERENCES users(id),outcome VARCHAR(20) NOT NULL CHECK(outcome IN ('CONFIRMED','INCONCLUSIVE','DISPUTED')),
 observed_at TIMESTAMP NOT NULL,method VARCHAR(100) NOT NULL CHECK(length(trim(method))>0),
 note VARCHAR(2000) NOT NULL CHECK(length(trim(note))>0),recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 UNIQUE(farm_id,session_id,session_version),
 FOREIGN KEY(farm_id,session_id,cohort_version,record_id)
  REFERENCES vaccination_review_cohort_records(farm_id,session_id,cohort_version,record_id)
);
CREATE INDEX idx_vaccination_review_latest ON vaccination_review_decisions(farm_id,session_id,record_id,review_input_version,session_version DESC);
CREATE TABLE vaccination_reviewer_events (
 id UUID PRIMARY KEY,farm_id UUID NOT NULL,session_id UUID NOT NULL,membership_id UUID NOT NULL,
 actor_id UUID NOT NULL REFERENCES users(id),session_version BIGINT NOT NULL,
 reason VARCHAR(2000) NOT NULL CHECK(length(trim(reason))>0),recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 UNIQUE(farm_id,session_id,session_version),
 FOREIGN KEY(farm_id,session_id) REFERENCES vaccination_execution_sessions(farm_id,id),
 FOREIGN KEY(farm_id,membership_id) REFERENCES farm_memberships(farm_id,id)
);
CREATE TABLE vaccination_session_resolutions (
 id UUID PRIMARY KEY,farm_id UUID NOT NULL,session_id UUID NOT NULL,session_version BIGINT NOT NULL,
 cohort_version BIGINT,kind VARCHAR(16) NOT NULL CHECK(kind IN ('ACCEPT','DISPUTE','CANCEL','AMEND')),
 actor_id UUID NOT NULL REFERENCES users(id),reason VARCHAR(2000) NOT NULL CHECK(length(trim(reason))>0),
 recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),UNIQUE(farm_id,session_id,session_version),
 FOREIGN KEY(farm_id,session_id) REFERENCES vaccination_execution_sessions(farm_id,id),
 FOREIGN KEY(farm_id,session_id,cohort_version) REFERENCES vaccination_review_cohorts(farm_id,session_id,cohort_version)
);
ALTER TABLE notifications ADD COLUMN verification_event_key VARCHAR(120);
CREATE UNIQUE INDEX uq_vaccination_notification_event ON notifications(farm_id,recipient_user_id,verification_event_key)
 WHERE related_resource_type='VACCINATION_SESSION';
CREATE FUNCTION vaccination_review_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Vaccination review history is append-only' USING ERRCODE='23514'; END; $$;
CREATE TRIGGER immutable_vaccination_reviews BEFORE UPDATE ON vaccination_review_decisions FOR EACH ROW EXECUTE FUNCTION vaccination_review_immutable();
CREATE TRIGGER immutable_vaccination_reviewer_events BEFORE UPDATE ON vaccination_reviewer_events FOR EACH ROW EXECUTE FUNCTION vaccination_review_immutable();
CREATE TRIGGER immutable_vaccination_resolutions BEFORE UPDATE ON vaccination_session_resolutions FOR EACH ROW EXECUTE FUNCTION vaccination_review_immutable();
CREATE TRIGGER immutable_vaccination_cohorts BEFORE UPDATE ON vaccination_review_cohorts FOR EACH ROW EXECUTE FUNCTION vaccination_review_immutable();
CREATE TRIGGER immutable_vaccination_cohort_records BEFORE UPDATE ON vaccination_review_cohort_records FOR EACH ROW EXECUTE FUNCTION vaccination_review_immutable();
CREATE TRIGGER immutable_vaccination_samples BEFORE UPDATE ON vaccination_review_samples FOR EACH ROW EXECUTE FUNCTION vaccination_review_immutable();
