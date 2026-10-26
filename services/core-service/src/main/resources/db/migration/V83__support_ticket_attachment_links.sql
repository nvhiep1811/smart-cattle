-- Existing replies keep sequence/version and command keys. No historical opening is fabricated.
ALTER TABLE support_ticket_messages
    ADD COLUMN command_scope VARCHAR(20) NOT NULL DEFAULT 'MESSAGE',
    DROP CONSTRAINT support_ticket_messages_sequence_check,
    DROP CONSTRAINT support_ticket_messages_content_check,
    DROP CONSTRAINT support_ticket_messages_ticket_id_sender_user_id_command_ke_key,
    ADD CONSTRAINT ck_ticket_message_scope CHECK (
        (command_scope='OPENING' AND sequence=0 AND length(btrim(content)) BETWEEN 1 AND 10000)
        OR (command_scope='MESSAGE' AND sequence>0 AND (content='' OR length(btrim(content)) BETWEEN 1 AND 10000))),
    ADD CONSTRAINT uq_ticket_message_command UNIQUE(ticket_id,sender_user_id,command_scope,command_key);
CREATE UNIQUE INDEX uq_ticket_message_binding ON support_ticket_messages(id,ticket_id,sender_user_id,command_scope);
CREATE UNIQUE INDEX uq_ticket_creator_binding ON support_tickets(id,farm_id,created_by);
CREATE UNIQUE INDEX uq_attachment_ticket_parent ON attachments(id,farm_id,uploader_id,purpose,support_ticket_id);

CREATE TABLE support_ticket_draft_consumptions (
    draft_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    uploader_id UUID NOT NULL,
    purpose VARCHAR(40) NOT NULL CHECK(purpose='SUPPORT_TICKET_CREATE'),
    ticket_id UUID NOT NULL UNIQUE,
    UNIQUE(draft_id,farm_id,uploader_id,ticket_id),
    FOREIGN KEY(draft_id,farm_id,uploader_id,purpose) REFERENCES attachment_drafts(id,farm_id,uploader_id,purpose),
    FOREIGN KEY(ticket_id,farm_id,uploader_id) REFERENCES support_tickets(id,farm_id,created_by)
);
CREATE TRIGGER ticket_draft_consumption_immutable BEFORE UPDATE ON support_ticket_draft_consumptions
    FOR EACH ROW EXECUTE FUNCTION attachment_binding_immutable();

CREATE TABLE support_ticket_attachment_links (
    attachment_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    uploader_id UUID NOT NULL,
    purpose VARCHAR(40) NOT NULL,
    ticket_id UUID NOT NULL,
    message_id UUID NOT NULL,
    message_scope VARCHAR(20) NOT NULL,
    source_ticket_id UUID,
    draft_id UUID,
    position INTEGER NOT NULL CHECK(position BETWEEN 0 AND 4),
    UNIQUE(message_id,position),
    CHECK((purpose='SUPPORT_TICKET_MESSAGE' AND message_scope='MESSAGE'
        AND source_ticket_id IS NOT NULL AND source_ticket_id=ticket_id AND draft_id IS NULL)
        OR (purpose='SUPPORT_TICKET_CREATE' AND message_scope='OPENING' AND source_ticket_id IS NULL AND draft_id IS NOT NULL)),
    FOREIGN KEY(attachment_id,farm_id,purpose) REFERENCES attachment_bindings(attachment_id,farm_id,purpose),
    FOREIGN KEY(attachment_id,farm_id,uploader_id,purpose,source_ticket_id) REFERENCES attachments(id,farm_id,uploader_id,purpose,support_ticket_id),
    FOREIGN KEY(attachment_id,farm_id,uploader_id,purpose,draft_id) REFERENCES attachments(id,farm_id,uploader_id,purpose,draft_id),
    FOREIGN KEY(ticket_id,farm_id) REFERENCES support_tickets(id,farm_id),
    FOREIGN KEY(message_id,ticket_id,uploader_id,message_scope) REFERENCES support_ticket_messages(id,ticket_id,sender_user_id,command_scope),
    FOREIGN KEY(draft_id,farm_id,uploader_id,ticket_id) REFERENCES support_ticket_draft_consumptions(draft_id,farm_id,uploader_id,ticket_id)
);
CREATE TRIGGER ticket_attachment_link_immutable BEFORE UPDATE ON support_ticket_attachment_links
    FOR EACH ROW EXECUTE FUNCTION attachment_binding_immutable();

CREATE FUNCTION support_ticket_message_files_valid() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target UUID; message_content TEXT; file_count BIGINT; file_bytes BIGINT; invalid_file BOOLEAN;
BEGIN
    IF TG_TABLE_NAME='support_ticket_messages' THEN target=NEW.id;
    ELSIF TG_OP='DELETE' THEN target=OLD.message_id;
    ELSE target=NEW.message_id; END IF;
    SELECT content INTO message_content FROM support_ticket_messages WHERE id=target;
    IF NOT FOUND THEN RETURN NULL; END IF;
    SELECT count(*),coalesce(sum(a.actual_bytes),0),
        coalesce(bool_or(a.state<>'BOUND' OR (l.draft_id IS NOT NULL AND d.consumed_at IS NULL)),false)
        INTO file_count,file_bytes,invalid_file
        FROM support_ticket_attachment_links l JOIN attachments a ON a.id=l.attachment_id
        LEFT JOIN attachment_drafts d ON d.id=l.draft_id WHERE l.message_id=target;
    IF (message_content='' AND file_count=0) OR file_count>5 OR file_bytes>20971520 OR invalid_file THEN
        RAISE EXCEPTION 'Invalid support ticket attachments' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER ticket_message_files_valid AFTER INSERT OR UPDATE ON support_ticket_messages
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION support_ticket_message_files_valid();
CREATE CONSTRAINT TRIGGER ticket_link_files_valid AFTER INSERT OR UPDATE OR DELETE ON support_ticket_attachment_links
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION support_ticket_message_files_valid();
