-- SQL CHECK accepts UNKNOWN. Explicit non-null guards also protect non-application writes.
ALTER TABLE notification_installations ADD CONSTRAINT ck_notification_installation_active_material
    CHECK (state<>'ACTIVE' OR (token_fingerprint IS NOT NULL AND token_ciphertext IS NOT NULL));
