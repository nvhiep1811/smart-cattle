-- Auth-owned logout proof, independent of refresh-token expiry/cleanup and farm membership.
CREATE TABLE revoked_authentication_origins (
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_version BIGINT NOT NULL CHECK (token_version>=0),
    authentication_generation BIGINT NOT NULL CHECK (authentication_generation>=0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY(user_id,token_version,authentication_generation)
);

-- A rotated token alone is not a logout. Only an entirely revoked family is closed.
INSERT INTO revoked_authentication_origins(user_id,token_version,authentication_generation)
SELECT DISTINCT r.user_id,r.token_version,r.authentication_generation FROM refresh_tokens r
WHERE r.revoked=true AND NOT EXISTS (
    SELECT 1 FROM refresh_tokens live WHERE live.family_id=r.family_id AND live.revoked=false
)
ON CONFLICT DO NOTHING;
