CREATE TABLE farm_ai_policies (
    farm_id UUID PRIMARY KEY REFERENCES farms(id),
    mode VARCHAR(16) NOT NULL CHECK (mode IN ('PLATFORM','BYOK','HYBRID')),
    revision BIGINT NOT NULL CHECK (revision > 0),
    platform_fallback_consent BOOLEAN NOT NULL DEFAULT false,
    consent_actor_id UUID REFERENCES users(id),
    consent_at TIMESTAMPTZ,
    updated_by UUID NOT NULL REFERENCES users(id),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK ((mode='HYBRID' AND platform_fallback_consent AND consent_actor_id IS NOT NULL AND consent_at IS NOT NULL)
        OR (mode<>'HYBRID' AND NOT platform_fallback_consent AND consent_actor_id IS NULL AND consent_at IS NULL))
);
CREATE TABLE farm_ai_provider_keys (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    provider VARCHAR(16) NOT NULL CHECK (provider IN ('OPENAI','ANTHROPIC','GEMINI','DEEPSEEK')),
    revision BIGINT NOT NULL CHECK (revision > 0),
    storage_revision BIGINT NOT NULL DEFAULT 1 CHECK (storage_revision > 0),
    status VARCHAR(16) NOT NULL CHECK (status IN ('CONFIGURED','REVOKED')),
    wrapping_key_id VARCHAR(64),
    encrypted_key BYTEA,
    updated_by UUID NOT NULL REFERENCES users(id),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(farm_id,provider),
    CHECK ((status='CONFIGURED' AND wrapping_key_id ~ '^[A-Za-z0-9_-]{1,64}$'
        AND wrapping_key_id IS NOT NULL AND encrypted_key IS NOT NULL AND octet_length(encrypted_key) BETWEEN 29 AND 16413)
        OR (status='REVOKED' AND wrapping_key_id IS NULL AND encrypted_key IS NULL))
);
CREATE TABLE farm_ai_settings_events (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    actor_id UUID REFERENCES users(id),
    operation VARCHAR(32) NOT NULL CHECK (operation IN ('POLICY_CHANGED','KEY_SAVED','KEY_REVOKED','KEY_REWRAPPED')),
    provider VARCHAR(16) CHECK (provider IN ('OPENAI','ANTHROPIC','GEMINI','DEEPSEEK')),
    credential_id UUID REFERENCES farm_ai_provider_keys(id),
    revision BIGINT NOT NULL CHECK (revision > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK (actor_id IS NOT NULL OR operation='KEY_REWRAPPED')
);
CREATE INDEX ix_farm_ai_events_farm_time ON farm_ai_settings_events(farm_id,created_at,id);
CREATE INDEX ix_farm_ai_keys_rewrap ON farm_ai_provider_keys(wrapping_key_id,id) WHERE status='CONFIGURED';
