-- Đợt 1b (5.6): allow owners to attach purchase/sale papers (JPEG/PNG/PDF) via LOT_DOCUMENT_CREATE draft on
-- self-intake (no work task), assigned intake, or directly into a lot's cabinet (/production-batches/{lot}/documents).

ALTER TABLE attachments DROP CONSTRAINT attachments_purpose_check;
ALTER TABLE attachments ADD CONSTRAINT attachments_purpose_check CHECK (purpose IN (
    'FARM_CHAT_MESSAGE',
    'SUPPORT_CONVERSATION_MESSAGE', 'SUPPORT_TICKET_MESSAGE',
    'SUPPORT_CONVERSATION_CREATE', 'SUPPORT_TICKET_CREATE',
    'VACCINATION_EVIDENCE', 'WORK_TASK_EVIDENCE', 'HEALTH_RECORD_EVIDENCE',
    'LOT_DOCUMENT', 'LOT_DOCUMENT_CREATE'
));

ALTER TABLE attachment_drafts DROP CONSTRAINT attachment_drafts_purpose_check;
ALTER TABLE attachment_drafts ADD CONSTRAINT attachment_drafts_purpose_check CHECK (purpose IN (
    'SUPPORT_CONVERSATION_CREATE', 'SUPPORT_TICKET_CREATE', 'LOT_DOCUMENT_CREATE'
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
);

-- Allow lot_documents to belong to an intake order (self-intake) or directly to a lot without a work_task_id.
ALTER TABLE lot_document_pages DROP CONSTRAINT fk_lot_document_page_set;
ALTER TABLE lot_document_pages DROP CONSTRAINT lot_document_pages_document_id_farm_id_work_task_id_fkey;
ALTER TABLE lot_document_pages DROP CONSTRAINT lot_document_pages_attachment_id_farm_id_purpose_work_task_fkey;
ALTER TABLE lot_document_pages DROP CONSTRAINT lot_document_pages_purpose_check;

ALTER TABLE lot_document_page_sets DROP CONSTRAINT lot_document_page_sets_document_id_farm_id_work_task_id_fkey;
ALTER TABLE lot_document_page_sets DROP CONSTRAINT lot_document_page_sets_id_farm_id_work_task_id_document_id_key;

ALTER TABLE lot_documents ALTER COLUMN work_task_id DROP NOT NULL;
ALTER TABLE lot_documents ADD COLUMN intake_order_id UUID REFERENCES intake_orders(id);
ALTER TABLE lot_documents ADD CONSTRAINT uq_lot_documents_id_farm UNIQUE (id, farm_id);
ALTER TABLE lot_documents ADD CONSTRAINT ck_lot_document_scope
    CHECK (work_task_id IS NOT NULL OR intake_order_id IS NOT NULL OR production_batch_id IS NOT NULL);
CREATE INDEX idx_lot_documents_order ON lot_documents(farm_id, intake_order_id) WHERE intake_order_id IS NOT NULL;

ALTER TABLE lot_document_page_sets ALTER COLUMN work_task_id DROP NOT NULL;
ALTER TABLE lot_document_page_sets ADD CONSTRAINT fk_lot_document_page_sets_doc
    FOREIGN KEY (document_id, farm_id) REFERENCES lot_documents(id, farm_id);
ALTER TABLE lot_document_page_sets ADD CONSTRAINT uq_lot_document_page_sets_doc
    UNIQUE (id, farm_id, document_id);

ALTER TABLE lot_document_pages ALTER COLUMN work_task_id DROP NOT NULL;
ALTER TABLE lot_document_pages ADD CONSTRAINT lot_document_pages_purpose_check
    CHECK (purpose IN ('LOT_DOCUMENT', 'LOT_DOCUMENT_CREATE'));
ALTER TABLE lot_document_pages ADD CONSTRAINT fk_lot_document_pages_doc
    FOREIGN KEY (document_id, farm_id) REFERENCES lot_documents(id, farm_id);
ALTER TABLE lot_document_pages ADD CONSTRAINT fk_lot_document_page_set
    FOREIGN KEY (set_id, farm_id, document_id) REFERENCES lot_document_page_sets(id, farm_id, document_id);
