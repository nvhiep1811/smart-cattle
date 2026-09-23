ALTER TABLE farm_memberships
    ADD COLUMN sync_scope_version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE farm_memberships
    ADD CONSTRAINT ck_farm_memberships_sync_scope_version
        CHECK (sync_scope_version >= 0);
