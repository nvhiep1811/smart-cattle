-- Non-clinical photos must never point at an animal's health record.
ALTER TABLE late_health_reports ADD UNIQUE (farm_id,id);
ALTER TABLE attachments ADD COLUMN late_report_id uuid,
    ADD FOREIGN KEY (farm_id,late_report_id) REFERENCES late_health_reports(farm_id,id),
    ADD UNIQUE (id,farm_id,purpose,late_report_id),
    ADD CHECK ((purpose='LATE_HEALTH_EVIDENCE') = (late_report_id IS NOT NULL));

ALTER TABLE attachments DROP CONSTRAINT attachments_purpose_check;
ALTER TABLE attachments ADD CONSTRAINT attachments_purpose_check CHECK (purpose IN (
    'FARM_CHAT_MESSAGE',
    'SUPPORT_CONVERSATION_MESSAGE', 'SUPPORT_TICKET_MESSAGE',
    'SUPPORT_CONVERSATION_CREATE', 'SUPPORT_TICKET_CREATE',
    'VACCINATION_EVIDENCE', 'WORK_TASK_EVIDENCE', 'HEALTH_RECORD_EVIDENCE', 'LATE_HEALTH_EVIDENCE',
    'LOT_DOCUMENT', 'LOT_DOCUMENT_CREATE'
));

ALTER TABLE attachments DROP CONSTRAINT ck_attachment_typed_parent;
ALTER TABLE attachments ADD CONSTRAINT ck_attachment_typed_parent CHECK (
    (purpose='FARM_CHAT_MESSAGE' AND chat_conversation_id IS NOT NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL)
    OR (purpose='SUPPORT_CONVERSATION_MESSAGE' AND support_conversation_id IS NOT NULL AND chat_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL)
    OR (purpose='SUPPORT_TICKET_MESSAGE' AND support_ticket_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL)
    OR (purpose IN ('SUPPORT_CONVERSATION_CREATE','SUPPORT_TICKET_CREATE') AND draft_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL)
    OR (purpose='LOT_DOCUMENT_CREATE' AND draft_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL AND declared_media_type IN ('image/png','image/jpeg','application/pdf'))
    OR (purpose='VACCINATION_EVIDENCE' AND vaccination_session_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL AND declared_media_type IN ('image/png','image/jpeg'))
    OR (purpose='WORK_TASK_EVIDENCE' AND work_task_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND health_record_id IS NULL AND declared_media_type IN ('image/png','image/jpeg'))
    OR (purpose='LOT_DOCUMENT' AND work_task_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND health_record_id IS NULL AND declared_media_type IN ('image/png','image/jpeg','application/pdf'))
    OR (purpose='HEALTH_RECORD_EVIDENCE' AND health_record_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND declared_media_type IN ('image/png','image/jpeg'))
    OR (purpose='LATE_HEALTH_EVIDENCE' AND health_record_id IS NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND declared_media_type IN ('image/png','image/jpeg'))
);

CREATE TABLE late_health_photo_links (
    attachment_id uuid PRIMARY KEY,
    farm_id uuid NOT NULL,
    purpose varchar(40) NOT NULL CHECK (purpose='LATE_HEALTH_EVIDENCE'),
    late_report_id uuid NOT NULL,
    photo_set_id uuid NOT NULL,
    position integer NOT NULL CHECK (position BETWEEN 0 AND 9),
    UNIQUE (late_report_id,position),
    FOREIGN KEY (attachment_id,farm_id,purpose) REFERENCES attachment_bindings(attachment_id,farm_id,purpose),
    FOREIGN KEY (attachment_id,farm_id,purpose,late_report_id) REFERENCES attachments(id,farm_id,purpose,late_report_id)
);
CREATE TRIGGER late_health_photo_immutable BEFORE UPDATE ON late_health_photo_links
    FOR EACH ROW EXECUTE FUNCTION attachment_binding_immutable();
