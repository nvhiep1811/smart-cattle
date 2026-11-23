-- Tủ hồ sơ của lô (Phase 3): the purchase papers of an intake, photographed page by page by the one doing it (JPEG/PNG,
-- through the shared attachment module: scanned, private storage), kept as named documents of the intake; once the owner
-- accepts the intake they are the papers of the lot its cows joined. A page is bound once and kept as saved; a document
-- is never deleted, only set aside (removed_at) while the work is open. Pages are uploaded for the intake's work task, so
-- the attachment's parent is work_task_id, as for a task's step photos.
ALTER TABLE attachments DROP CONSTRAINT attachments_purpose_check;
ALTER TABLE attachments ADD CONSTRAINT attachments_purpose_check CHECK (purpose IN ('FARM_CHAT_MESSAGE',
    'SUPPORT_CONVERSATION_MESSAGE', 'SUPPORT_TICKET_MESSAGE', 'SUPPORT_CONVERSATION_CREATE', 'SUPPORT_TICKET_CREATE',
    'VACCINATION_EVIDENCE', 'WORK_TASK_EVIDENCE', 'HEALTH_RECORD_EVIDENCE', 'LOT_DOCUMENT'));

ALTER TABLE attachments DROP CONSTRAINT ck_attachment_typed_parent;
ALTER TABLE attachments ADD CONSTRAINT ck_attachment_typed_parent CHECK (
 (purpose='FARM_CHAT_MESSAGE' AND chat_conversation_id IS NOT NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL)
 OR (purpose='SUPPORT_CONVERSATION_MESSAGE' AND support_conversation_id IS NOT NULL AND chat_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL)
 OR (purpose='SUPPORT_TICKET_MESSAGE' AND support_ticket_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL)
 OR (purpose IN ('SUPPORT_CONVERSATION_CREATE','SUPPORT_TICKET_CREATE') AND draft_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL)
 OR (purpose='VACCINATION_EVIDENCE' AND vaccination_session_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND work_task_id IS NULL AND health_record_id IS NULL AND declared_media_type IN ('image/png','image/jpeg'))
 OR (purpose IN ('WORK_TASK_EVIDENCE','LOT_DOCUMENT') AND work_task_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND health_record_id IS NULL AND declared_media_type IN ('image/png','image/jpeg'))
 OR (purpose='HEALTH_RECORD_EVIDENCE' AND health_record_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL AND vaccination_session_id IS NULL AND work_task_id IS NULL AND declared_media_type IN ('image/png','image/jpeg'))
);

-- One paper of an intake: its name, what kind it is, who kept it; the lot once the intake is accepted.
CREATE TABLE lot_documents (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    work_task_id UUID NOT NULL,
    production_batch_id UUID,
    name VARCHAR(120) NOT NULL CHECK (length(btrim(name)) BETWEEN 1 AND 120),
    kind VARCHAR(20) NOT NULL CHECK (kind IN ('INVOICE', 'CONTRACT', 'QUARANTINE', 'OTHER')),
    created_by UUID NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    renamed_by UUID REFERENCES users(id),
    renamed_at TIMESTAMPTZ,
    removed_by UUID REFERENCES users(id),
    removed_at TIMESTAMPTZ,
    FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id),
    FOREIGN KEY (farm_id, production_batch_id) REFERENCES production_batches(farm_id, id),
    UNIQUE (id, farm_id, work_task_id),
    CONSTRAINT ck_lot_document_renamed CHECK ((renamed_by IS NULL) = (renamed_at IS NULL)),
    CONSTRAINT ck_lot_document_removed CHECK ((removed_by IS NULL) = (removed_at IS NULL)),
    -- Set aside, a paper is never the lot's.
    CONSTRAINT ck_lot_document_removed_no_lot CHECK (removed_at IS NULL OR production_batch_id IS NULL)
);
CREATE INDEX idx_lot_documents_task ON lot_documents(farm_id, work_task_id);
CREATE INDEX idx_lot_documents_lot ON lot_documents(farm_id, production_batch_id) WHERE production_batch_id IS NOT NULL;

-- Its pages in order (twenty at most), each a scanned photo bound once (uq_attachment_work_task_scope, V135, keys it).
CREATE TABLE lot_document_pages (
    attachment_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    purpose VARCHAR(40) NOT NULL CHECK (purpose = 'LOT_DOCUMENT'),
    work_task_id UUID NOT NULL,
    document_id UUID NOT NULL,
    position INTEGER NOT NULL CHECK (position BETWEEN 0 AND 19),
    UNIQUE (document_id, position),
    FOREIGN KEY (attachment_id, farm_id, purpose) REFERENCES attachment_bindings(attachment_id, farm_id, purpose),
    FOREIGN KEY (attachment_id, farm_id, purpose, work_task_id) REFERENCES attachments(id, farm_id, purpose, work_task_id),
    FOREIGN KEY (document_id, farm_id, work_task_id) REFERENCES lot_documents(id, farm_id, work_task_id)
);
CREATE TRIGGER lot_document_page_immutable BEFORE UPDATE ON lot_document_pages
    FOR EACH ROW EXECUTE FUNCTION attachment_binding_immutable();
