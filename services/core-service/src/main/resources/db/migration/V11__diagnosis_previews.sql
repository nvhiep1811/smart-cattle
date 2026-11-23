-- Technical UC10 previews only: no clinical-history record is created by analysis.
-- Apply to production only through the normal, reviewed deployment workflow.
CREATE TABLE diagnosis_previews (
 id UUID PRIMARY KEY,
 farm_id UUID NOT NULL REFERENCES farms(id),
 cattle_id UUID NOT NULL,
 created_by UUID NOT NULL,
 result JSONB NOT NULL CHECK (jsonb_typeof(result) = 'object'),
 image_sha256 VARCHAR(64) NOT NULL CHECK (image_sha256 ~ '^[0-9a-f]{64}$'),
 media_type VARCHAR(30) NOT NULL CHECK (media_type IN ('image/png','image/jpeg')),
 note VARCHAR(1000),
 created_at TIMESTAMPTZ NOT NULL,
 expires_at TIMESTAMPTZ NOT NULL CHECK (expires_at > created_at),
 state VARCHAR(20) NOT NULL CHECK (state IN ('PENDING_SAVE','SAVING','SAVED','EXPIRED')),
 version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
 attempt_token UUID,
 lease_expires_at TIMESTAMPTZ,
 diagnosis_id UUID,
 FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id),
 FOREIGN KEY(farm_id,created_by) REFERENCES farm_memberships(farm_id,user_id),
 UNIQUE(farm_id,id),
 CHECK (
   (state IN ('PENDING_SAVE','EXPIRED') AND attempt_token IS NULL AND lease_expires_at IS NULL AND diagnosis_id IS NULL)
   OR (state = 'SAVING' AND version > 0 AND attempt_token IS NOT NULL AND lease_expires_at IS NOT NULL
       AND lease_expires_at > created_at AND diagnosis_id IS NULL)
   OR (state = 'SAVED' AND version > 0 AND attempt_token IS NOT NULL AND lease_expires_at IS NULL
       AND diagnosis_id IS NOT NULL AND diagnosis_id = id)
 )
);
CREATE INDEX idx_diagnosis_preview_owner ON diagnosis_previews(farm_id,created_by,created_at,id);
CREATE INDEX idx_diagnosis_preview_expiry ON diagnosis_previews(expires_at,id)
 WHERE state IN ('PENDING_SAVE','SAVING');
-- The final-save slice must bind diagnosis_id to permanent history and update both atomically.
-- There is deliberately no public endpoint or scheduled deletion in this migration.
