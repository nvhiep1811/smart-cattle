-- Additive READ presentation metadata and source-bound action hints for agent messages.
-- Existing rows keep NULL values and remain readable with their original stored shape.
ALTER TABLE agent_messages
    ADD COLUMN reply_locale VARCHAR(64),
    ADD COLUMN presentation_version SMALLINT,
    ADD COLUMN suggested_action JSONB;

ALTER TABLE agent_messages
    ADD CONSTRAINT ck_agent_message_reply_locale
        CHECK (reply_locale IS NULL OR (
            length(btrim(reply_locale)) BETWEEN 1 AND 64
            AND reply_locale !~ '[\x00-\x1F\x7F]'
        )),
    ADD CONSTRAINT ck_agent_message_presentation_version
        CHECK (presentation_version IS NULL OR presentation_version >= 1),
    ADD CONSTRAINT ck_agent_message_suggested_action
        CHECK (suggested_action IS NULL OR (
            role = 'ASSISTANT'
            AND reply_kind = 'READ'
            AND jsonb_typeof(suggested_action) = 'object'
            AND octet_length(suggested_action::text) <= 2048
            AND jsonb_typeof(suggested_action->'toolName') = 'string'
            AND length(btrim(suggested_action->>'toolName')) BETWEEN 1 AND 80
            AND jsonb_typeof(suggested_action->'sourceMessageId') = 'string'
            AND (suggested_action->>'sourceMessageId') ~ '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$'
        ));
