ALTER TABLE agent_messages
    DROP CONSTRAINT ck_agent_message_reply_kind;

ALTER TABLE agent_messages
    ADD CONSTRAINT ck_agent_message_reply_kind
        CHECK (reply_kind IS NULL OR reply_kind IN ('READ', 'ADVICE', 'CLARIFICATION', 'UNSUPPORTED', 'FAILURE'));
