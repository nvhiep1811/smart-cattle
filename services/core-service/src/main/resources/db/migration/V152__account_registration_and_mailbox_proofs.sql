-- Account activation and mailbox ownership are distinct: CODE activation is not a mailbox proof.
CREATE TABLE account_registration_drafts (
    id UUID PRIMARY KEY,
    username VARCHAR(50) NOT NULL UNIQUE,
    email VARCHAR(150) NOT NULL UNIQUE CHECK (email=lower(btrim(email))),
    password_hash VARCHAR(255) NOT NULL,
    display_name VARCHAR(150),
    token_hash CHAR(64) NOT NULL UNIQUE CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    token_expires_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    email_key VARCHAR(200) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL,
    CHECK (token_expires_at<=expires_at)
);
CREATE INDEX account_registration_expiry_idx ON account_registration_drafts(expires_at);

CREATE TABLE account_mailbox_proofs (
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    normalized_email VARCHAR(150) NOT NULL CHECK (normalized_email=lower(btrim(normalized_email))),
    provenance VARCHAR(30) NOT NULL CHECK (provenance IN ('REGISTRATION','WORKER_EMAIL')),
    verified_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY(user_id,normalized_email)
);

