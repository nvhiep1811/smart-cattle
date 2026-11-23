-- Photos of a work task's steps, through the shared attachment module (scan, private storage, owner-scoped reads).
-- The assignee uploads JPEG/PNG for their own open task; a bound set of photos fills one photo step of its spec.
-- Existing purposes keep their parent rules; each one now also requires work_task_id to be empty.
ALTER TABLE attachments ADD COLUMN work_task_id UUID;
ALTER TABLE attachments ADD CONSTRAINT fk_attachment_work_task
    FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id);

ALTER TABLE attachments DROP CONSTRAINT attachments_purpose_check;
ALTER TABLE attachments ADD CONSTRAINT attachments_purpose_check CHECK (purpose IN ('FARM_CHAT_MESSAGE',
    'SUPPORT_CONVERSATION_MESSAGE', 'SUPPORT_TICKET_MESSAGE', 'SUPPORT_CONVERSATION_CREATE', 'SUPPORT_TICKET_CREATE',
    'VACCINATION_EVIDENCE', 'WORK_TASK_EVIDENCE'));

ALTER TABLE attachments DROP CONSTRAINT ck_attachment_typed_parent;
ALTER TABLE attachments ADD CONSTRAINT ck_attachment_typed_parent CHECK (
 (purpose='FARM_CHAT_MESSAGE' AND chat_conversation_id IS NOT NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL)
 OR (purpose='SUPPORT_CONVERSATION_MESSAGE' AND support_conversation_id IS NOT NULL AND chat_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL)
 OR (purpose='SUPPORT_TICKET_MESSAGE' AND support_ticket_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL)
 OR (purpose IN ('SUPPORT_CONVERSATION_CREATE','SUPPORT_TICKET_CREATE') AND draft_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL)
 OR (purpose='VACCINATION_EVIDENCE' AND vaccination_session_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND work_task_id IS NULL AND declared_media_type IN ('image/png','image/jpeg'))
 OR (purpose='WORK_TASK_EVIDENCE' AND work_task_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND declared_media_type IN ('image/png','image/jpeg'))
);
CREATE UNIQUE INDEX uq_attachment_work_task_scope ON attachments(id, farm_id, purpose, work_task_id);

-- One bound set of photos for one step (evidence index) of a task, by its uploader.
CREATE TABLE work_task_evidence_files (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    work_task_id UUID NOT NULL,
    evidence_index INTEGER NOT NULL CHECK (evidence_index BETWEEN 0 AND 11),
    uploader_id UUID NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id)
);
CREATE INDEX idx_work_task_evidence_files_task ON work_task_evidence_files(farm_id, work_task_id, evidence_index);

CREATE TABLE work_task_evidence_file_links (
    attachment_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    purpose VARCHAR(40) NOT NULL CHECK (purpose = 'WORK_TASK_EVIDENCE'),
    work_task_id UUID NOT NULL,
    evidence_file_id UUID NOT NULL REFERENCES work_task_evidence_files(id),
    position INTEGER NOT NULL CHECK (position BETWEEN 0 AND 4),
    UNIQUE (evidence_file_id, position),
    FOREIGN KEY (attachment_id, farm_id, purpose) REFERENCES attachment_bindings(attachment_id, farm_id, purpose),
    FOREIGN KEY (attachment_id, farm_id, purpose, work_task_id) REFERENCES attachments(id, farm_id, purpose, work_task_id)
);
CREATE TRIGGER work_task_evidence_link_immutable BEFORE UPDATE ON work_task_evidence_file_links
    FOR EACH ROW EXECUTE FUNCTION attachment_binding_immutable();
