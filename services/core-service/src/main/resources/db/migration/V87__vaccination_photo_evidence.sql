-- Additive private evidence; existing attachment purposes keep their original parent constraints.
ALTER TABLE attachments ADD COLUMN vaccination_session_id UUID;
ALTER TABLE attachments ADD CONSTRAINT fk_attachment_vaccination_session
    FOREIGN KEY(farm_id,vaccination_session_id) REFERENCES vaccination_execution_sessions(farm_id,id);
DO $$ DECLARE parent_check RECORD; BEGIN
    FOR parent_check IN SELECT conname FROM pg_constraint WHERE conrelid='attachments'::regclass AND contype='c'
        AND pg_get_constraintdef(oid) LIKE '%chat_conversation_id%'
    LOOP EXECUTE format('ALTER TABLE attachments DROP CONSTRAINT %I',parent_check.conname); END LOOP;
END $$;
ALTER TABLE attachments ADD CONSTRAINT ck_attachment_typed_parent CHECK (
 (purpose='FARM_CHAT_MESSAGE' AND chat_conversation_id IS NOT NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL)
 OR (purpose='SUPPORT_CONVERSATION_MESSAGE' AND support_conversation_id IS NOT NULL AND chat_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL)
 OR (purpose='SUPPORT_TICKET_MESSAGE' AND support_ticket_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL)
 OR (purpose IN ('SUPPORT_CONVERSATION_CREATE','SUPPORT_TICKET_CREATE') AND draft_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND vaccination_session_id IS NULL)
 OR (purpose='VACCINATION_EVIDENCE' AND vaccination_session_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND declared_media_type IN ('image/png','image/jpeg'))
);
CREATE UNIQUE INDEX uq_attachment_vaccination_scope ON attachments(id,farm_id,purpose,vaccination_session_id);

-- Current designation, with command/audit write API implemented in V5. No global role is added.
CREATE TABLE vaccination_session_reviewers (
 farm_id UUID NOT NULL, session_id UUID PRIMARY KEY, membership_id UUID NOT NULL,
 designated_by UUID NOT NULL REFERENCES users(id), designated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 FOREIGN KEY(farm_id,session_id) REFERENCES vaccination_execution_sessions(farm_id,id),
 FOREIGN KEY(farm_id,membership_id) REFERENCES farm_memberships(farm_id,id)
);
CREATE TABLE vaccination_evidence (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL, session_id UUID NOT NULL, record_id UUID,
 kind VARCHAR(32) NOT NULL CHECK(kind IN ('VIAL_LABEL_BEFORE','VIAL_LABEL_AFTER','EMPTY_VIAL','CATTLE_IDENTIFICATION','REVIEW_OBSERVATION')),
 uploader_id UUID NOT NULL REFERENCES users(id), client_capture_id VARCHAR(128) NOT NULL CHECK(length(trim(client_capture_id))>0),
 capture_source VARCHAR(20) NOT NULL CHECK(capture_source IN ('IN_APP_CAMERA','LIBRARY','UNKNOWN')),
 claimed_captured_at TIMESTAMP, server_received_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 latitude DOUBLE PRECISION, longitude DOUBLE PRECISION, accuracy_meters DOUBLE PRECISION,
 note VARCHAR(2000), session_version BIGINT NOT NULL CHECK(session_version>0),
 UNIQUE(farm_id,session_id,id), UNIQUE(farm_id,session_id,uploader_id,client_capture_id),
 FOREIGN KEY(farm_id,session_id) REFERENCES vaccination_execution_sessions(farm_id,id),
 FOREIGN KEY(farm_id,session_id,record_id) REFERENCES vaccination_execution_record_links(farm_id,session_id,record_id),
 CHECK ((kind IN ('CATTLE_IDENTIFICATION','REVIEW_OBSERVATION')) = (record_id IS NOT NULL)),
 CHECK ((latitude IS NULL AND longitude IS NULL AND accuracy_meters IS NULL) OR
    (latitude IS NOT NULL AND longitude IS NOT NULL AND latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180
     AND (accuracy_meters IS NULL OR (accuracy_meters>=0 AND accuracy_meters<'Infinity'::double precision))))
);
CREATE INDEX idx_vaccination_evidence_session ON vaccination_evidence(farm_id,session_id,server_received_at,id);
CREATE TABLE vaccination_evidence_attachment_links (
 attachment_id UUID PRIMARY KEY, farm_id UUID NOT NULL, purpose VARCHAR(40) NOT NULL CHECK(purpose='VACCINATION_EVIDENCE'),
 session_id UUID NOT NULL, evidence_id UUID NOT NULL, position INTEGER NOT NULL CHECK(position BETWEEN 0 AND 4),
 UNIQUE(evidence_id,position),
 FOREIGN KEY(attachment_id,farm_id,purpose) REFERENCES attachment_bindings(attachment_id,farm_id,purpose),
 FOREIGN KEY(attachment_id,farm_id,purpose,session_id) REFERENCES attachments(id,farm_id,purpose,vaccination_session_id),
 FOREIGN KEY(farm_id,session_id,evidence_id) REFERENCES vaccination_evidence(farm_id,session_id,id)
);
CREATE TRIGGER vaccination_evidence_immutable BEFORE UPDATE ON vaccination_evidence
 FOR EACH ROW EXECUTE FUNCTION attachment_binding_immutable();
CREATE TRIGGER vaccination_evidence_link_immutable BEFORE UPDATE ON vaccination_evidence_attachment_links
 FOR EACH ROW EXECUTE FUNCTION attachment_binding_immutable();
