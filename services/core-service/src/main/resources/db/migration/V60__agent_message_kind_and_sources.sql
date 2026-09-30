ALTER TABLE agent_messages
    ADD COLUMN reply_kind VARCHAR(20),
    ADD COLUMN source_refs JSONB;

ALTER TABLE agent_messages
    ADD CONSTRAINT ck_agent_message_reply_kind
        CHECK (reply_kind IS NULL OR reply_kind IN ('READ', 'ADVICE', 'CLARIFICATION', 'UNSUPPORTED')),
    ADD CONSTRAINT ck_agent_message_sources
        CHECK (source_refs IS NULL OR (
            jsonb_typeof(source_refs) = 'array'
            AND jsonb_array_length(source_refs) <= 10
            AND octet_length(source_refs::text) <= 2048
        ));
