-- Additive migration; no guessed farm mapping for legacy users.
ALTER TABLE users ADD COLUMN platform_role VARCHAR(30);
ALTER TABLE users ADD COLUMN token_version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE users ADD COLUMN row_version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE refresh_tokens ADD COLUMN token_version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE users ADD CONSTRAINT ck_users_platform_role CHECK (platform_role IS NULL OR platform_role = 'SUPER_ADMIN');
UPDATE users SET platform_role = 'SUPER_ADMIN' WHERE role = 'ROLE_ADMIN';
ALTER TABLE refresh_tokens ALTER COLUMN token TYPE VARCHAR(512);
CREATE TABLE farms (
 id UUID PRIMARY KEY, name VARCHAR(150) NOT NULL, address VARCHAR(500),
 status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','SUSPENDED','CLOSED')),
 created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP, version BIGINT NOT NULL DEFAULT 0
);
CREATE TABLE farm_memberships (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), user_id UUID NOT NULL REFERENCES users(id),
 farm_role VARCHAR(30) NOT NULL CHECK (farm_role IN ('FARM_OWNER','FIELD_WORKER')),
 status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','DISABLED')),
 created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP, version BIGINT NOT NULL DEFAULT 0, UNIQUE(farm_id,user_id)
);
CREATE INDEX idx_memberships_user ON farm_memberships(user_id);
CREATE UNIQUE INDEX uq_owner_primary_farm ON farm_memberships(user_id) WHERE farm_role = 'FARM_OWNER';
CREATE UNIQUE INDEX uq_farm_owner ON farm_memberships(farm_id) WHERE farm_role = 'FARM_OWNER';
-- Minimal default subscription for UC19; paid billing is a later phase.
CREATE TABLE service_plans (
 id UUID PRIMARY KEY, code VARCHAR(50) NOT NULL UNIQUE, name VARCHAR(150) NOT NULL,
 price NUMERIC(19,2) NOT NULL CHECK (price >= 0), is_default BOOLEAN NOT NULL DEFAULT FALSE,
 status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','DISABLED'))
);
CREATE UNIQUE INDEX uq_default_plan ON service_plans(is_default) WHERE is_default;
INSERT INTO service_plans(id,code,name,price,is_default)
 VALUES ('00000000-0000-0000-0000-000000000001','DEFAULT','Default plan',0,TRUE);
CREATE TABLE farm_subscriptions (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), service_plan_id UUID NOT NULL REFERENCES service_plans(id),
 status VARCHAR(20) NOT NULL CHECK (status IN ('ACTIVE','EXPIRED','CANCELLED')),
 started_at TIMESTAMPTZ NOT NULL, expires_at TIMESTAMPTZ, auto_renew BOOLEAN NOT NULL DEFAULT FALSE,
 CHECK (expires_at IS NULL OR expires_at > started_at)
);
CREATE UNIQUE INDEX uq_active_subscription ON farm_subscriptions(farm_id) WHERE status = 'ACTIVE';
