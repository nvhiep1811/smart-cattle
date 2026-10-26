# BYOK / Hybrid operations

Default OFF. Do not edit production data, keys or enable flags merely by following this runbook. Apply additive Flyway V108 through the normal approved rollout; do not modify old migrations or drop credential tables on rollback.

## Provisioning

1. Create an independent cryptographically random 32-byte wrapping key, Base64 encoded in a protected file. Do not reuse JWT, email, DB or provider keys. Restrict directory/file ACL to the service identity and designated operators; exclude from Git, logs, general app config exports and unencrypted backups.
2. Copy the [placeholder configuration](../../infrastructure/mcp/ai-credentials-operator.yaml.example) to an operator-only location. Bind `app.ai.credentials.key-files.<id>` to protected absolute paths; `active-key-id` must exist. At most 16 wrapping keys; symlink/non-regular/oversized/invalid files fail startup.
3. Supply it using the existing external Spring configuration mechanism. The production service must receive native TLS (`server.ssl` or the existing native TLS connector). A proxy may re-encrypt to Core and must verify upstream identity. Keep `server.forward-headers-strategy=none`; do not enable forwarded transport substitution. Do not expose an HTTP secret-entry path to users.
4. Enable Gateway and credentials only after operator route configuration, keyring recovery and the Owner UI have been checked. HYBRID has its own OFF-by-default operator flag; each Owner must also consent. BYOK can start without platform keys, but PLATFORM/consented fallback still fails CONFIGURATION when its operator key is missing. No invented/default credentials.
5. Prefer a test farm/vendor sandbox first. A successful save is not vendor validation. Do not place tenant keys in environment variables, prompts or MCP tools. Four supported adapters do not mean all four routes are enabled.

BYOK does not require enabling MCP: a normal Core native TLS listener can be configured using Spring `server.ssl.enabled`, `server.ssl.key-store` and protected keystore credentials in the operator profile. The existing optional MCP TLS connector is another native listener when MCP itself is legitimately configured. The sample gateway's HTTP-only upstream is **not** automatically a BYOK secret-entry deployment; configure and verify re-encryption/appropriate HTTPS routing before FE uses these APIs. Do not send a key to HTTP to discover that the backend rejects it.

AES-256-GCM envelope format 1 binds farm, provider, credential ID and revision through AAD. The database stores ciphertext and metadata only. JVM/SDK immutable strings may retain plaintext in memory until garbage collection/client disposal; zeroing temporary byte arrays is not a claim that all SDK memory is erased. Restrict heap dumps, debugger/JMX access and core dumps accordingly. Do not enable wire/header/body logs.

## Provider key rotation and incident response

Owner replaces the key through HTTPS using the current revision. New attempts validate revision even on cache hit. Existing physical calls may continue; no cancellation or provider refund guarantee. Revocation clears the current ciphertext, does not change mode, and never silently falls back to PLATFORM. Revoke/rotate at the provider as well if compromise is suspected; database revocation cannot invalidate provider-side copies or old backups.

Audit `farm_ai_settings_events` retains safe actor/farm/provider/operation/revision only. API metadata is Owner-only, not an administrative secret-retrieval mechanism. Investigate without exporting payloads, prompts or raw provider exceptions. Existing global admission/rate limits remain enforced for BYOK.

## Wrapping-key rotation

1. Back up ciphertext DB and keyring separately with protected recovery access. Prove both can be recovered before retiring an old key; losing all wrapping keys makes encrypted provider credentials unrecoverable. Expired backups can still need old wrapping keys under retention policy.
2. Add new random key under a new ID, retain old IDs for decryption, set new active ID. Do not change bytes under an existing ID.
3. Stop inference operationally; run the aware binary with `app.ai.gateway.enabled=false` and `app.ai.credentials.maintenance=REWRAP`. The coordinator blocks **all** Agent inference, including legacy PLATFORM, during maintenance. No public maintenance endpoint is added.
4. Startup performs one batch of at most 200 old-key rows, then exits the runner normally (it does not shut down the application). For a one-off maintenance process, stop it after completion; repeat starts for additional batches. Counts examined/rewrapped/skipped are safe to log. Stop on errors and investigate; do not disable AEAD validation.
5. Rewrap uses credential + storage revision CAS. Concurrent key replacement/revocation is skipped, never overwritten or resurrected. Wrapping rotation does not change credential/policy revision, payer or consent. If skipped rows remain, retry with current state.
6. In the isolated DB, count CONFIGURED rows whose wrapping key ID differs from the active ID. Only after zero old rows, recovery checks and backup-retention review may an operator retire old wrapping material. Restore `maintenance=NONE`, then normal Gateway configuration.

The runner requires Gateway OFF and never loops without a batch bound. No `.env` mutation, reset, provider call or production activation is part of automatic rewrap.

## Shutdown / rollback

- Aware binary: disable Hybrid/credentials/Gateway as needed. Farms still selecting BYOK/HYBRID are denied until the Owner explicitly chooses PLATFORM or the configuration is repaired. Metadata/revoke remain available under current Owner authority.
- Older pre-BYOK binary: stop Agent inference **before** deploying it. Such a binary cannot enforce new payer policies. Do not claim that disabling a new flag on the old binary protects BYOK. Alternative: affected Owners explicitly choose PLATFORM before rollback under normal authorization.
- Keep V108 tables and ciphertext for forward recovery; no destructive down migration. Do not reset dev/production schemas.

## Gates not implied by backend tests

Live vendor smoke tests require explicit opt-in, owned credentials and bounded billing. FE/mobile must verify HTTPS, no key persistence/echo, clear consent, revision conflicts and role changes. Production activation, recovery key custody, upstream TLS identity and capacity/load acceptance remain operator gates.
