# Backend cleanup review — 2026-09-30

## Scope and boundaries

Reviewed current Core domains (auth/onboarding/workers, cattle/operations, offline sync, subscription/payment, support/notifications, agent and diagnosis/email), internal AI ingestion/model inference, deployment configuration and current OpenAPI/handoff. This combines source/caller inspection, two read-only domain audits, safe reproductions and regression tests. It is not an exhaustive security certification, production load test or FE acceptance.

Existing user changes and historical applied migrations were preserved. No real `.env` values are reproduced here; no provider credentials, business data or current containers were changed by the audit. FE/mobile demos are not the authoritative contract and were not modified.

## Approved cleanup implemented

- Three verification/invitation public POST routes now use the existing 16 KiB authentication JSON cap before MVC, including chunked/unknown-length bodies. OpenAPI documents 413/429; valid bodies remain readable downstream.
- Removed unused `JwtProperties`, `AppProperties.Cors` and `PasswordReset.from` bindings. Active JWT/CORS/reset URL and `MAIL_FROM` configuration remain functional.
- Removed unused demo env names `APP_NAME`, `APP_ENV`, `AI_SERVICE_URL`, `AI_SERVICE_TIMEOUT`, `MAX_FILE_SIZE_MB`, `ALLOWED_IMAGE_TYPES` from `.env.example`. Documented actual `APP_AI_*`, `DIAGNOSIS_MAX_IMAGE_BYTES` and `AI_MAX_*` controls instead.
- Removed unused `R2_ACCOUNT_ID`/`R2_PUBLIC_DOMAIN` mappings and production requirements. R2 still needs endpoint/access key/secret/bucket; media remains private with signed access.
- Documented actual reconciliation HTTP 429/cooldown in the subscription-order contract. This does not change payment state transitions.

## Approved runtime fixes

| Gap reproduced/confirmed | Resolution and regression |
| --- | --- |
| Valid plan name `Premium %{literal}` made receipt validation throw inside settlement transaction. | One-pass substitution of the original template; values remain literal, including nested placeholder-looking text, dollars and backslashes. Tests verify entitlement/receipt commit and replay creates one receipt. |
| Slow first send leased all waiting emails under one batch deadline. | Each scan leases one message immediately before each send, bounded by `EMAIL_OUTBOX_BATCH_SIZE`. Two-worker integration test observes one in-flight lease while the other worker delivers waiting messages. Existing retry/expiry/fencing remain. |
| Fifty oldest RETRYABLE settlements permanently occupied the bounded pending selection. | V71 persists `last_attempt_at`; retries sort by last attempt (creation for untouched legacy rows) and deterministic ID. A test with 50 failing rows exposes and applies the later valid payment while preserving all failures for retry. |
| NaN logits became `HEALTHY` with confidence 100%. | Validate logits shape/type/finiteness and probabilities before classification. Invalid output produces existing `500 INFERENCE_FAILED`, never a successful diagnosis. |
| A 1×65000 input passed decode but attempted a 4,259,840,000-pixel resize (~12.78 GB RGB). | Reject intermediate resize over `AI_MAX_IMAGE_PIXELS` before allocation; HTTP 413 remains `IMAGE_TOO_LARGE`. Safe reproduction mocked resize rather than allocating large memory. Normal-image tensor is checked against the exact previous transform. |
| Configured model metadata/tensor contract could silently disagree with hardcoded class semantics. | Validate float input/output shapes, preprocessing dimensions, class mapping, finite normalization and threshold at initialization. Invalid artifacts remain unavailable; actual packaged EfficientNet ONNX tests still pass. |

### Deployment implications

V71 is additive: one nullable UTC last-attempt column plus a partial retry-order index; existing settlements/payment events and their status are retained. Apply Flyway before starting the new Core binary. Tests applied migrations only on dedicated schemas; this audit did not upgrade the running dev deployment.

V70's previously documented legacy password-flag guard still applies. Stop old Core instances during that upgrade; do not clear flags manually or modify old migrations to bypass it.

Email remains at-least-once. A send exceeding its own lease, or SMTP acceptance followed by a crash before result commit, can still redeliver; one-row claiming removes the separate avoidable waiting-batch expiry problem, not this inherent tradeoff.

## Retained deliberately / follow-up candidates

- Historical migrations, the documented deprecated cattle-intake route, framework-discovered controllers/advice/config and shared provider abstractions are not dead code merely because direct references are sparse.
- Scheduled plan-change state `RETRYABLE` exists in legacy DB constraints/readers but no current writer was found. Do not drop it or reinterpret existing data without a compatibility/recovery decision. This is separate from actively used payment-settlement RETRYABLE.
- Support ticket/conversation-specific 404 advice is active and produces existing FE error codes. Consolidation into the common ErrorCode handler is optional structural cleanup, not a runtime fix; do not delete it outright.
- AI direct dependencies `boto3`, `opencv-python`, `pydantic-settings` have no current application import/caller. Removing them and OpenCV OS libraries is a separate lockfile/image-build cleanup; some packages can remain transitively required. No dependency versions/lockfile were silently changed here.
- Gateway currently waits for AI readiness even when inference is optional/disabled. Consider switching only its AI dependency to container-started once tested with NGINX service-name resolution; retain Core readiness and fail-closed AI readiness. Not changed in this approved runtime slice.
- The tensor reference test uses a uniform-color image, sufficient for shape/normalization but weak at detecting future crop-offset/interpolation drift. A gradient/checkerboard portrait/landscape test is a minor coverage follow-up; current transform source is unchanged.
- Package features/limits remain metadata in this cleanup patch; a subsequent user request on 2026-09-30 reopened entitlement/quota enforcement for a separate design review. No quota values or feature restrictions have been inferred from free-text catalog fields or silently enabled here. Access-token remaining TTL after logout remains the previously accepted contract. No PUSH channels, extra UC or business thresholds were added during this slice.

## Verification

Completed evidence: initial cleanup RED→GREEN filter/MVC tests; full Core cleanup regression; approved runtime RED→GREEN tests; focused Core outbox/settlement/dispatch/migration/config regression; all 51 AI tests including real packaged ONNX; dev/prod Compose interpolation checks with dummy values, not real `.env` contents.

Independent reviewer reported no Critical, one Important (inconsistent `classes`/`class_to_idx` not being validated) and the Minor tensor-reference coverage gap above. The Important was independently reproduced with three RED failures, including readiness incorrectly returning 200, then fixed with all 51 AI tests GREEN. The reviewer was closed; no duplicate review agent remains open.

Final full Core regression completed successfully (exit 0). A clean Core package build passed; JAR inspection confirmed V71 is included and obsolete JwtProperties/AppProperties.Cors/Auth RegisterRequest bytecode is absent. After the clean build, seven config/auth/outbox/settlement/migration suites passed: 58 tests, zero failures/errors/skips. AI all 51 tests and compileall passed. Whitespace checks passed. All three audit/review subagents were closed and task commands completed; no test containers were created or removed.

A Compose configuration check is not a rebuilt-image or live-integration test. SMTP inbox arrival, FE deep-link opening, UI/mobile offline synchronization and production load acceptance remain separate gates.

## Follow-up — 2026-10-01

At the cleanup checkpoint above, entitlement enforcement was a subsequent
design, not an implemented result of this audit. That separate approved slice
has now completed its [implementation plan](../superpowers/plans/2026-09-30-subscription-entitlement-enforcement.md).
The [entitlement handoff](subscription-entitlements-handoff.md) records the typed
policy, immutable paid snapshots, capacity/capability guards and controlled
legacy rollout. `features`/`limits` remain descriptive metadata.

Final Core regression: 214 suites / 1,440 tests, zero failures/errors and 10
conditional skips; clean package passed with Spring Boot 4.1.1. ENFORCE was
verified only on isolated test schemas. This does not alter the historical audit
evidence above or prove FE/provider acceptance. Real enforcement remains
unactivated; commercial quota values and controlled legacy rollout still require
operator/product decisions.
