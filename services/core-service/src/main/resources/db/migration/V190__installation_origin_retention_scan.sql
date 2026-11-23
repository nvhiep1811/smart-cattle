-- Bounded keyset-like oldest-reviewed scheduling; valid devices cannot starve revoked origins.
ALTER TABLE notification_installations ADD COLUMN origin_checked_at TIMESTAMPTZ NOT NULL DEFAULT 'epoch';
CREATE INDEX idx_notification_installation_origin_review ON notification_installations(origin_checked_at,id)
    WHERE state='ACTIVE';
