ALTER TABLE users ADD COLUMN email_verified BOOLEAN NOT NULL DEFAULT TRUE;

CREATE TABLE farm_registration_drafts (
    id UUID PRIMARY KEY,
    username VARCHAR(50) NOT NULL UNIQUE,
    email VARCHAR(150) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    display_name VARCHAR(150),
    farm_name VARCHAR(150) NOT NULL,
    address VARCHAR(500),
    country_code CHAR(2) NOT NULL,
    province_code CHAR(2),
    token_hash CHAR(64) NOT NULL UNIQUE,
    token_expires_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    email_key VARCHAR(200) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT farm_registration_draft_country CHECK (country_code ~ '^[A-Z]{2}$'),
    CONSTRAINT farm_registration_draft_expiry CHECK (token_expires_at <= expires_at)
);

CREATE INDEX farm_registration_draft_expiry_idx ON farm_registration_drafts(expires_at);
