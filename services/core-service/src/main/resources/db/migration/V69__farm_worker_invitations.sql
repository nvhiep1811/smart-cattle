CREATE TABLE farm_worker_invitations (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id) ON DELETE CASCADE,
    membership_id UUID NOT NULL REFERENCES farm_memberships(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash CHAR(64) NOT NULL UNIQUE,
    token_expires_at TIMESTAMPTZ NOT NULL,
    email_key VARCHAR(200) NOT NULL UNIQUE,
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT farm_worker_invitation_status CHECK (status IN ('PENDING','ACCEPTED','REVOKED'))
);

CREATE UNIQUE INDEX farm_worker_invitation_pending_idx
    ON farm_worker_invitations(membership_id) WHERE status='PENDING';
CREATE INDEX farm_worker_invitation_expiry_idx
    ON farm_worker_invitations(token_expires_at) WHERE status='PENDING';
