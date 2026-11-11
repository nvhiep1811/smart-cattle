-- Account-scoped device bindings. No plaintext push tokens or recoverable installation secrets.
CREATE TABLE notification_installations (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id),
    project_id UUID NOT NULL,
    environment VARCHAR(32) NOT NULL CHECK (environment ~ '^[a-z][a-z0-9-]{0,31}$'),
    platform VARCHAR(10) NOT NULL CHECK (platform IN ('ANDROID','IOS')),
    locale VARCHAR(2) NOT NULL CHECK (locale IN ('vi','en')),
    binding_generation BIGINT NOT NULL CHECK (binding_generation>0),
    user_token_version BIGINT NOT NULL CHECK (user_token_version>=0),
    authentication_generation BIGINT NOT NULL CHECK (authentication_generation>=0),
    state VARCHAR(12) NOT NULL CHECK (state IN ('ACTIVE','REVOKED','DISABLED')),
    secret_hash BYTEA NOT NULL CHECK (octet_length(secret_hash)=32),
    token_fingerprint BYTEA,
    token_ciphertext BYTEA,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CHECK ((state='ACTIVE' AND octet_length(token_fingerprint)=32 AND octet_length(token_ciphertext)>=30)
        OR (state<>'ACTIVE' AND token_fingerprint IS NULL AND token_ciphertext IS NULL))
);
CREATE UNIQUE INDEX uq_notification_installation_active_token
    ON notification_installations(project_id,environment,token_fingerprint) WHERE state='ACTIVE';
CREATE INDEX idx_notification_installation_account ON notification_installations(user_id,id);

CREATE TABLE notification_installation_audit (
    installation_id UUID NOT NULL REFERENCES notification_installations(id),
    binding_generation BIGINT NOT NULL CHECK (binding_generation>0),
    actor_user_id UUID NOT NULL REFERENCES users(id),
    action VARCHAR(12) NOT NULL CHECK (action IN ('REGISTER','UPDATE','REBIND','ROTATE','REVOKE','DISABLE')),
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (installation_id,binding_generation)
);
