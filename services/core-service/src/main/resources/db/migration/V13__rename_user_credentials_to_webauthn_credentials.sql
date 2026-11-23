-- ==================================================
-- SmartCattle Core Service Schema V13
-- Clarify the storage name for WebAuthn/Passkey credentials.
-- ==================================================

ALTER TABLE IF EXISTS user_credentials
    RENAME TO webauthn_credentials;

ALTER INDEX IF EXISTS idx_user_credentials_user
    RENAME TO idx_webauthn_credentials_user;

ALTER INDEX IF EXISTS idx_user_credentials_device
    RENAME TO idx_webauthn_credentials_device;
