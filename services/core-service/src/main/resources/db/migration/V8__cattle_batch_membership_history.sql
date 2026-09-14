-- Record only what is known at cutover. Do not backdate legacy batch membership to intake.
CREATE TABLE batch_history_cutover (
 singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK(singleton),
 recorded_at TIMESTAMPTZ NOT NULL,
 effective_from TIMESTAMP NOT NULL
);
INSERT INTO batch_history_cutover VALUES (TRUE,statement_timestamp(),statement_timestamp() AT TIME ZONE 'Asia/Ho_Chi_Minh');

CREATE TABLE cattle_batch_memberships (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL, cattle_id UUID NOT NULL,
 production_batch_id UUID,
 effective_from TIMESTAMP NOT NULL, effective_to TIMESTAMP,
 recorded_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 source VARCHAR(20) NOT NULL CHECK(source IN ('INTAKE','CUTOVER','REASSIGN')),
 CHECK(effective_to IS NULL OR effective_to>=effective_from),
 FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id),
 FOREIGN KEY(farm_id,production_batch_id) REFERENCES production_batches(farm_id,id)
);
CREATE UNIQUE INDEX uq_cattle_batch_current ON cattle_batch_memberships(farm_id,cattle_id) WHERE effective_to IS NULL;
CREATE INDEX idx_cattle_batch_history ON cattle_batch_memberships(farm_id,production_batch_id,effective_from,effective_to);

-- Same lock order as application commands. A row write serializes competing writers,
-- including REPEATABLE READ transactions (which must retry on serialization failure).
-- No extension or shared public-schema object is required.
CREATE FUNCTION enforce_cattle_batch_interval() RETURNS trigger LANGUAGE plpgsql
SET search_path FROM CURRENT AS $$
BEGIN
 IF TG_OP='UPDATE' AND (NEW.farm_id IS DISTINCT FROM OLD.farm_id OR NEW.cattle_id IS DISTINCT FROM OLD.cattle_id) THEN
   RAISE EXCEPTION 'Membership identity is immutable' USING ERRCODE='23514';
 END IF;
 UPDATE farms SET version=version WHERE id=NEW.farm_id;
 IF EXISTS(SELECT 1 FROM cattle_batch_memberships h
   WHERE h.farm_id=NEW.farm_id AND h.cattle_id=NEW.cattle_id AND h.id<>NEW.id
     AND tsrange(h.effective_from,h.effective_to,'[)') && tsrange(NEW.effective_from,NEW.effective_to,'[)')) THEN
   RAISE EXCEPTION 'Overlapping cattle batch membership' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER cattle_batch_interval_guard BEFORE INSERT OR UPDATE ON cattle_batch_memberships
FOR EACH ROW EXECUTE FUNCTION enforce_cattle_batch_interval();

INSERT INTO cattle_batch_memberships(id,farm_id,cattle_id,production_batch_id,effective_from,source)
SELECT gen_random_uuid(),c.farm_id,c.id,c.production_batch_id,h.effective_from,'CUTOVER'
FROM cattle c CROSS JOIN batch_history_cutover h WHERE c.deleted_at IS NULL AND c.status='ACTIVE';
