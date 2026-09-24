# Passkey registration: recent password verification

Passkey enrollment now requires an authenticated password recheck. An access token's `iat` is not used as proof of recent authentication, so refreshing a session does not extend the five-minute window.

1. Send `POST /api/v1/auth/passkey/reauthenticate` with the current bearer access token and JSON body `{"password":"<current password>"}`.
2. The server verifies the password and returns a short-lived opaque `data.proof` plus `data.expiresAt`. The proof is single-use, bound to the account's current token version, and expires after five minutes. The server stores only its SHA-256 key in Redis.
3. Send `POST /api/v1/auth/passkey/register-options` with the same bearer token and header `X-Passkey-Reauth-Proof: <data.proof>`. This consumes the proof and returns the normal WebAuthn registration options.
4. Complete `POST /api/v1/auth/passkey/register-verify` using the returned registration ID within the existing five-minute WebAuthn ceremony window. The original password-verification time must still be within five minutes, and account-wide credential invalidation during the ceremony rejects registration.

The new endpoint is rate-limited. Clients must not log or persist the proof; request a new proof if it expires or the options endpoint rejects it. These changes are backend/API contract only; demo web/mobile clients are not updated here.
