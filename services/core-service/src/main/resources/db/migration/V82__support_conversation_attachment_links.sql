-- Preserve the original manifest scope; CREATE files retain their owned draft.
CREATE UNIQUE INDEX uq_attachment_support_parent ON attachments(id,farm_id,uploader_id,purpose,support_conversation_id);
CREATE UNIQUE INDEX uq_attachment_support_draft ON attachments(id,farm_id,uploader_id,purpose,draft_id);
CREATE UNIQUE INDEX uq_support_conversation_creator ON support_conversations(id,farm_id,opened_by);
CREATE UNIQUE INDEX uq_support_message_binding ON support_messages(id,conversation_id,sender_user_id,command_scope);

CREATE TABLE support_conversation_draft_consumptions (
    draft_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    uploader_id UUID NOT NULL,
    purpose VARCHAR(40) NOT NULL CHECK (purpose='SUPPORT_CONVERSATION_CREATE'),
    conversation_id UUID NOT NULL UNIQUE,
    UNIQUE (draft_id,farm_id,uploader_id,conversation_id),
    FOREIGN KEY (draft_id,farm_id,uploader_id,purpose) REFERENCES attachment_drafts(id,farm_id,uploader_id,purpose),
    FOREIGN KEY (conversation_id,farm_id,uploader_id) REFERENCES support_conversations(id,farm_id,opened_by)
);
CREATE TRIGGER support_draft_consumption_immutable BEFORE UPDATE ON support_conversation_draft_consumptions
    FOR EACH ROW EXECUTE FUNCTION attachment_binding_immutable();

CREATE TABLE support_conversation_attachment_links (
    attachment_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    uploader_id UUID NOT NULL,
    purpose VARCHAR(40) NOT NULL,
    conversation_id UUID NOT NULL,
    message_id UUID NOT NULL,
    message_scope VARCHAR(20) NOT NULL,
    source_conversation_id UUID,
    draft_id UUID,
    position INTEGER NOT NULL CHECK (position BETWEEN 0 AND 4),
    UNIQUE (message_id,position),
    CHECK ((purpose='SUPPORT_CONVERSATION_MESSAGE' AND message_scope='MESSAGE'
            AND source_conversation_id IS NOT NULL AND source_conversation_id=conversation_id AND draft_id IS NULL)
        OR (purpose='SUPPORT_CONVERSATION_CREATE' AND message_scope='CREATE'
            AND source_conversation_id IS NULL AND draft_id IS NOT NULL)),
    FOREIGN KEY (attachment_id,farm_id,purpose) REFERENCES attachment_bindings(attachment_id,farm_id,purpose),
    FOREIGN KEY (attachment_id,farm_id,uploader_id,purpose,source_conversation_id)
        REFERENCES attachments(id,farm_id,uploader_id,purpose,support_conversation_id),
    FOREIGN KEY (attachment_id,farm_id,uploader_id,purpose,draft_id)
        REFERENCES attachments(id,farm_id,uploader_id,purpose,draft_id),
    FOREIGN KEY (conversation_id,farm_id) REFERENCES support_conversations(id,farm_id),
    FOREIGN KEY (message_id,conversation_id,uploader_id,message_scope)
        REFERENCES support_messages(id,conversation_id,sender_user_id,command_scope),
    FOREIGN KEY (draft_id,farm_id,uploader_id,conversation_id)
        REFERENCES support_conversation_draft_consumptions(draft_id,farm_id,uploader_id,conversation_id)
);
CREATE TRIGGER support_conversation_attachment_link_immutable BEFORE UPDATE ON support_conversation_attachment_links
    FOR EACH ROW EXECUTE FUNCTION attachment_binding_immutable();

ALTER TABLE support_messages DROP CONSTRAINT support_messages_content_check;
ALTER TABLE support_messages ADD CONSTRAINT ck_support_content_with_files
    CHECK ((command_scope='CREATE' AND length(btrim(content)) BETWEEN 1 AND 10000)
        OR (command_scope='MESSAGE' AND (content='' OR length(btrim(content)) BETWEEN 1 AND 10000)));

CREATE FUNCTION support_conversation_message_files_valid() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    target UUID;
    message_content TEXT;
    file_count BIGINT;
    file_bytes BIGINT;
    invalid_file BOOLEAN;
BEGIN
    IF TG_TABLE_NAME='support_messages' THEN target=NEW.id;
    ELSIF TG_OP='DELETE' THEN target=OLD.message_id;
    ELSE target=NEW.message_id;
    END IF;
    SELECT content INTO message_content FROM support_messages WHERE id=target;
    IF NOT FOUND THEN RETURN NULL; END IF;
    SELECT count(*),coalesce(sum(a.actual_bytes),0),
        coalesce(bool_or(a.state<>'BOUND' OR (l.draft_id IS NOT NULL AND d.consumed_at IS NULL)),false)
        INTO file_count,file_bytes,invalid_file
        FROM support_conversation_attachment_links l JOIN attachments a ON a.id=l.attachment_id
        LEFT JOIN attachment_drafts d ON d.id=l.draft_id WHERE l.message_id=target;
    IF (message_content='' AND file_count=0) OR file_count>5 OR file_bytes>20971520 OR invalid_file THEN
        RAISE EXCEPTION 'Invalid support conversation attachments' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER support_message_files_valid AFTER INSERT OR UPDATE ON support_messages
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION support_conversation_message_files_valid();
CREATE CONSTRAINT TRIGGER support_conversation_link_files_valid AFTER INSERT OR UPDATE OR DELETE ON support_conversation_attachment_links
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION support_conversation_message_files_valid();
