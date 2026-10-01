# Backend runtime cleanup implementation plan

> **For agentic workers:** Use superpowers:executing-plans inline, with TDD and a final independent review. Do not commit or push without a separate user request.

**Goal:** Fix the bounded runtime gaps approved during the backend cleanup audit without changing business policies or the model's normal preprocessing.

**Architecture:** Keep existing transactional email and asynchronous payment settlement boundaries. Email claims occur immediately before sending, and settlement selection uses persisted retry order. Vision validates its configured model contract and bounds intermediate image allocation before resizing.

**Tech stack:** Spring Boot/JdbcTemplate/PostgreSQL, Python/FastAPI/NumPy/ONNX Runtime/Pillow.

**Spec:** User-approved audit scope on 2026-09-30: literal one-pass email interpolation; just-in-time email claims; settlement retry fairness; finite model outputs/validated metadata; bounded resize. These are three independently testable slices, not new Use Cases.

## Global constraints

- Preserve existing dirty changes, historical migrations, `.env`, model weights, supported classes and normal image transform.
- Keep at-least-once email semantics; do not claim exactly-once SMTP delivery.
- No live SMTP/PayOS/Gemini/R2 calls or migration of the running dev database.
- Use existing PostgreSQL test 55432 and Redis test 16379; serialize Maven runs.
- Keep top-level Java imports, public API response/error contracts, and package features/limits metadata-only.

## Review focus

- Literal `%{...}` inside plan names must not be reparsed as template markup.
- Two email workers with a batch larger than one must not preclaim idle messages that outlive their lease.
- More than 50 failing settlements must not permanently hide a later valid payment; already-paid rights never become terminal merely due to retry count.
- NaN/Infinity, malformed logits and reversed class mappings must not yield successful diagnosis/readiness.
- Thin images must be rejected before oversized intermediate allocation; ordinary-image tensor values remain identical.

## Task 1 — Vision safety

Files: `services/ai-service/src/ai_service/{onnx_backend,inference}.py`, `services/ai-service/tests/test_onnx_backend_safety.py`, AI README.

Interface: preserve `predict(image) -> Mapping` and configured factory; use the existing `IMAGE_TOO_LARGE`/`INFERENCE_FAILED` envelopes.

- [x] Add fake-session tests for non-finite/wrong-shaped outputs and inconsistent input/output metadata, plus a mocked resize allocation test and a reference normal tensor.
- [x] Run the new unittest module; expect assertion failures for accepted unsafe inputs.
- [x] Validate model contract at construction, output shape/finite values before softmax, and cap intermediate pixels before resize. Preserve input-error classification.
- [x] Run all AI unittests, including the packaged real ONNX inference tests; expect zero failures.

## Task 2 — Literal email interpolation

Files: `integration/email/EmailTemplateRenderer.java`, `integration/email/EmailTemplateRendererTest.java`, `PaymentSettlementIntegrationTest.java` under Core source/test.

Interface: preserve `render(EmailTemplateRequest) -> EmailMessage` and `enqueue` validation.

- [x] Add renderer tests with `%{literal}` and `%{reference}` inside a plan name, and a paid-settlement receipt integration fixture.
- [x] Run focused Core tests; expect unresolved-variable failure/settlement rollback.
- [x] Replace only placeholders found in the original template once; injected values remain literal.
- [x] Rerun focused tests; expect receipt/outbox/entitlement to commit once.

## Task 3 — Just-in-time email claims

Files: `integration/email/EmailOutboxClaimService.java`, `EmailOutboxWorker.java`, their integration/concurrency tests.

Interface: claim at most one message per send iteration; `batch-size` remains the upper bound of deliveries attempted per scan, lease/result fencing remain in place.

- [x] Add a fake slow sender test with two workers and several messages; check no waiting message was leased by the first worker.
- [x] Run test; expect a waiting message to be SENDING in the old batch implementation.
- [x] Claim one row immediately before each bounded send iteration; preserve expiry cleanup and retry/result lease tokens.
- [x] Rerun outbox integration/concurrency tests; expect bounded batches, no duplicated waiting sends, and retries still passing.

## Task 4 — Settlement retry fairness

Files: `domain/subscription/repository/PaymentSettlementRepository.java`, isolated worker/settlement integration tests, one forward-only Flyway migration if persisted retry scheduling is required.

Interface: retain `pendingEventIds()` and `markRetryable`; select retries by oldest last-attempt time, with deterministic ID tie-break, moving failed rows behind untouched payments.

- [x] Create 50 retryable failures and a later eligible payment; after a failed pass, the latter must appear in the next bounded selection.
- [x] Run test; expect starvation under existing `ORDER BY created_at LIMIT 50`.
- [x] Persist/update retry ordering in a new migration and query; no terminal rejection/backdating of entitlement.
- [x] Rerun settlement, webhook replay and regional revenue regression tests.

## Task 5 — Handoff and verification

- [x] Update OpenAPI responses and email/vision handoff, recording actual safe probes and remaining optional cleanup.
- [x] Run full Core regression, Core package, all AI tests, Compose config checks using dummy values, and whitespace checks.
- [x] Independent read-only review of this slice; fix important findings with RED→GREEN, then close the reviewer.
- [x] Summarize actual test evidence and FE-only acceptance still pending. No commit/push.
