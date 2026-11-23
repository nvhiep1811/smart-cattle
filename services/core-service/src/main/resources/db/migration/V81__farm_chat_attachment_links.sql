-- Additive typed links. No storage I/O; legacy text messages/command keys remain unchanged.
CREATE UNIQUE INDEX uq_attachment_binding_scope ON attachments(id, farm_id, purpose);
CREATE UNIQUE INDEX uq_attachment_chat_binding_scope ON attachments(id, farm_id, purpose, chat_conversation_id);
CREATE UNIQUE INDEX uq_attachment_chat_message_parent ON farm_chat_messages(id, conversation_id);

CREATE TABLE attachment_bindings (
    attachment_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    purpose VARCHAR(40) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (attachment_id, farm_id, purpose),
    FOREIGN KEY (attachment_id, farm_id, purpose) REFERENCES attachments(id, farm_id, purpose)
);

CREATE TABLE farm_chat_attachment_links (
    attachment_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    purpose VARCHAR(40) NOT NULL CHECK (purpose='FARM_CHAT_MESSAGE'),
    conversation_id UUID NOT NULL,
    message_id UUID NOT NULL,
    position INTEGER NOT NULL CHECK (position BETWEEN 0 AND 4),
    UNIQUE (message_id, position),
    FOREIGN KEY (attachment_id, farm_id, purpose) REFERENCES attachment_bindings(attachment_id, farm_id, purpose),
    FOREIGN KEY (attachment_id, farm_id, purpose, conversation_id)
        REFERENCES attachments(id, farm_id, purpose, chat_conversation_id),
    FOREIGN KEY (conversation_id, farm_id) REFERENCES farm_chat_conversations(id, farm_id),
    FOREIGN KEY (message_id, conversation_id) REFERENCES farm_chat_messages(id, conversation_id)
);

CREATE FUNCTION attachment_binding_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Attachment bindings are immutable' USING ERRCODE='23514';
END $$;
CREATE TRIGGER attachment_binding_immutable BEFORE UPDATE ON attachment_bindings
    FOR EACH ROW EXECUTE FUNCTION attachment_binding_immutable();
CREATE TRIGGER farm_chat_attachment_link_immutable BEFORE UPDATE ON farm_chat_attachment_links
    FOR EACH ROW EXECUTE FUNCTION attachment_binding_immutable();

ALTER TABLE farm_chat_messages DROP CONSTRAINT farm_chat_messages_content_check;
ALTER TABLE farm_chat_messages ADD CONSTRAINT ck_chat_content_with_files
    CHECK (content='' OR length(btrim(content)) BETWEEN 1 AND 10000);

-- Check at COMMIT because inserting a file-only message and its links is one transaction.
-- Also recheck on link deletion; deleting a fixture's message in that transaction is safe.
CREATE FUNCTION farm_chat_message_files_valid() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    target UUID;
    message_content TEXT;
    file_count BIGINT;
    file_bytes BIGINT;
    not_bound BOOLEAN;
BEGIN
    IF TG_TABLE_NAME='farm_chat_messages' THEN target=NEW.id;
    ELSIF TG_OP='DELETE' THEN target=OLD.message_id;
    ELSE target=NEW.message_id;
    END IF;
    SELECT content INTO message_content FROM farm_chat_messages WHERE id=target;
    IF NOT FOUND THEN RETURN NULL; END IF;
    SELECT count(*),coalesce(sum(a.actual_bytes),0),coalesce(bool_or(a.state<>'BOUND'),false)
        INTO file_count,file_bytes,not_bound
        FROM farm_chat_attachment_links l JOIN attachments a ON a.id=l.attachment_id WHERE l.message_id=target;
    IF (message_content='' AND file_count=0) OR file_count>5 OR file_bytes>20971520 OR not_bound THEN
        RAISE EXCEPTION 'Invalid farm chat message attachments' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER farm_chat_message_files_valid AFTER INSERT OR UPDATE ON farm_chat_messages
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION farm_chat_message_files_valid();
CREATE CONSTRAINT TRIGGER farm_chat_link_files_valid AFTER INSERT OR UPDATE OR DELETE ON farm_chat_attachment_links
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION farm_chat_message_files_valid();
