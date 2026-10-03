-- V78 is already immutable. Strengthen receipt ownership and cross-farm actor lookups additively.
CREATE UNIQUE INDEX uq_attachment_draft_actor_scope ON attachment_drafts(id, farm_id, uploader_id);
CREATE UNIQUE INDEX uq_attachment_manifest_actor_scope ON attachments(id, farm_id, uploader_id);

ALTER TABLE attachment_command_receipts
    ADD CONSTRAINT fk_attachment_receipt_draft_scope
        FOREIGN KEY (draft_id, farm_id, actor_id) REFERENCES attachment_drafts(id, farm_id, uploader_id),
    ADD CONSTRAINT fk_attachment_receipt_manifest_scope
        FOREIGN KEY (attachment_id, farm_id, actor_id) REFERENCES attachments(id, farm_id, uploader_id);

CREATE INDEX idx_attachment_drafts_actor ON attachment_drafts(uploader_id, expires_at) WHERE consumed_at IS NULL;
CREATE INDEX idx_attachments_actor_unbound ON attachments(uploader_id) WHERE state NOT IN ('BOUND','DELETED');
