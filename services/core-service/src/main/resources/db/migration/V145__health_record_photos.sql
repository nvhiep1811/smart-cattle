-- Photos of a health report ("Báo bất thường"): the reporter uploads JPEG/PNG for their own record within a day of it,
-- through the shared attachment module (scan, private storage). Existing purposes keep their parent rules; each one now
-- also requires health_record_id to be empty.
ALTER TABLE attachments ADD COLUMN health_record_id UUID;
ALTER TABLE attachments ADD CONSTRAINT fk_attachment_health_record
    FOREIGN KEY (farm_id, health_record_id) REFERENCES health_records(farm_id, id);

ALTER TABLE attachments DROP CONSTRAINT attachments_purpose_check;
ALTER TABLE attachments ADD CONSTRAINT attachments_purpose_check CHECK (purpose IN ('FARM_CHAT_MESSAGE',
    'SUPPORT_CONVERSATION_MESSAGE', 'SUPPORT_TICKET_MESSAGE', 'SUPPORT_CONVERSATION_CREATE', 'SUPPORT_TICKET_CREATE',
    'VACCINATION_EVIDENCE', 'WORK_TASK_EVIDENCE', 'HEALTH_RECORD_EVIDENCE'));

ALTER TABLE attachments DROP CONSTRAINT ck_attachment_typed_parent;
ALTER TABLE attachments ADD CONSTRAINT ck_attachment_typed_parent CHECK (
 (purpose='FARM_CHAT_MESSAGE' AND chat_conversation_id IS NOT NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL)
 OR (purpose='SUPPORT_CONVERSATION_MESSAGE' AND support_conversation_id IS NOT NULL AND chat_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL)
 OR (purpose='SUPPORT_TICKET_MESSAGE' AND support_ticket_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL)
 OR (purpose IN ('SUPPORT_CONVERSATION_CREATE','SUPPORT_TICKET_CREATE') AND draft_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL)
 OR (purpose='VACCINATION_EVIDENCE' AND vaccination_session_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL AND declared_media_type IN ('image/png','image/jpeg'))
 OR (purpose='WORK_TASK_EVIDENCE' AND work_task_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND health_record_id IS NULL AND declared_media_type IN ('image/png','image/jpeg'))
 OR (purpose='HEALTH_RECORD_EVIDENCE' AND health_record_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND declared_media_type IN ('image/png','image/jpeg'))
);
CREATE UNIQUE INDEX uq_attachment_health_record_scope ON attachments(id, farm_id, purpose, health_record_id);

-- The photos bound to a report, in the order they were taken (up to 10); each bind call is one set.
CREATE TABLE health_record_photo_links (
    attachment_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    purpose VARCHAR(40) NOT NULL CHECK (purpose = 'HEALTH_RECORD_EVIDENCE'),
    health_record_id UUID NOT NULL,
    photo_set_id UUID NOT NULL,
    position INTEGER NOT NULL CHECK (position BETWEEN 0 AND 9),
    UNIQUE (health_record_id, position),
    FOREIGN KEY (attachment_id, farm_id, purpose) REFERENCES attachment_bindings(attachment_id, farm_id, purpose),
    FOREIGN KEY (attachment_id, farm_id, purpose, health_record_id) REFERENCES attachments(id, farm_id, purpose, health_record_id)
);
CREATE TRIGGER health_record_photo_link_immutable BEFORE UPDATE ON health_record_photo_links
    FOR EACH ROW EXECUTE FUNCTION attachment_binding_immutable();
