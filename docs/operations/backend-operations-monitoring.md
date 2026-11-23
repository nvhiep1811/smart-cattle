# Backend operational checks and payload retention

## Gateway and Core

Gateway `/health` is Nginx **liveness only**. `/ready` is a **container-loopback-only** short-timeout blackbox proxy of Core `/api/v1/actuator/health/readiness` (database/Redis included), used by the container healthcheck. It intentionally returns 403 to external callers. Neither depends on optional AI readiness. AI provider outages are not reasons to restart the gateway.

Run `python tools/operations/backend_probe.py --base-url http://localhost --core-readiness-url http://127.0.0.1:8080/api/v1/actuator/health/readiness` from the monitoring host with private access to Core. Do not expose Core's port publicly just for the probe. The probe has a finite timeout, exits nonzero when either liveness/readiness fails, and never prints response bodies or credentials. Production HTTPS is supported with standard certificate verification; do not disable TLS verification.

## Queues

`GET /api/v1/admin/operations/health` requires an active SUPER_ADMIN JWT, is rate-limited (30/minute) and sends `Cache-Control: no-store`. Only four aggregate queue dimensions are exposed. No general SQL, tenant IDs, object keys, recipient addresses or message content are available through this endpoint.

- `pending`: outstanding work/intents, including normal unexpired preview/upload intents. It is **not** a stalled-work count.
- `due`: eligible processing/recovery work at snapshot time. Existing retry/backoff and active leases are respected.
- `retryingOrFailed`: retries/failures; EMAIL includes DEAD messages, so it may remain nonzero after resolution.
- `oldestPendingAgeSeconds`: oldest outstanding intent/job age; null when empty. Pair with `due` and `enabled` rather than alerting on age alone.
- `lastSuccessAt`: last committed success transition recorded by database triggers since V96. EMAIL means SENT; attachments means READY/DELETED; diagnosis cleanup means removal of the cleanup record after object deletion. It is not evidence of delivery to an inbox, every job succeeding, or the scheduler polling when empty. Null is unknown/no observed success, not healthy.

An EMAIL attempt currently sending for the first time is not a retry/failure. A
PENDING email with a prior attempt, a SENDING email on its second or later
attempt, and DEAD emails are counted. An expired send lease is reflected in
`due` even before a retry starts. Attachment recovery respects the upload
writer lease plus its five-minute uncertainty grace unless the writer has
acknowledged closure; normal quarantine processing requires an unexpired intent.

Starting alert suggestions, to tune to deployment: Core readiness failure for two probes; due work accumulating for 10 minutes without forward progress; EMAIL DEAD increase; sustained cleanup retries; enabled=false while an operator expects delivery. Keep exported telemetry access authenticated/private. Host/process/disk monitoring and R2 credentials are deployment responsibilities.

## Approved retention

Terminal email (SENT/DEAD/CANCELED): erase recipient, plain variables and any encrypted payload **30 days after its final state update**. Keep ID, idempotency key, SHA-256 fingerprint and delivery metadata. JSONB canonicalization keeps replay matching independent of JSON field order. Same-key/same-message enqueue returns the existing ID even after redaction; a changed message is rejected. Active PENDING/SENDING jobs are not scrubbed merely because they were created long ago. Expired active messages become DEAD first. Each cleanup pass locks at most 100 rows with SKIP LOCKED.

Full business command receipts (`CattleCommandGuard`): **90 days from creation**; retain the compound dedupe key/request hash forever, erase response and mark the tombstone in batches of 100. The request guard checks age itself, so a delayed scheduler cannot cause an expired/null response to execute again. After authorization, matching replay returns HTTP 409 `IDEMPOTENCY_REPLAY_EXPIRED`. FE must not automatically retry with a new key; first reconcile through the resource's read API. A different request under the same key still conflicts.

Short-lived sale preview payloads retain their earlier expiry/scrubbing policy. Their receipt identity is no longer deleted by preview cleanup. Within the 90-day window, the existing domain reconstruction rules still apply; beyond it, no re-execution. ID/hash-only Sync/attachment receipts already contain no full response to scrub and retain their current replay semantics.

These hashes/keys may still be personal/business metadata; retention is data minimization, not a claim of complete anonymization. Legal/business-record deletion requires a separate policy. Backup ciphertext follows the independent backup retention policy, not live-table deletion.
