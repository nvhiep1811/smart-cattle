-- Per-farm bounded expiry cleanup. Existing global expiry indexes remain unchanged.
CREATE INDEX idx_sync_cursors_farm_expiry ON sync_cursors(farm_id,expires_at,token_hash);
CREATE INDEX idx_sync_snapshots_farm_expiry ON sync_snapshots(farm_id,expires_at,id);
