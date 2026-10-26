# Backend completion — approved 2026-09-27

Authority (updated 2026-09-28): subsequent approved product decisions, the user's
request to finish missing/partial backend workflows, current API contracts and
security/business invariants. BCKL.pdf (41 UC) is a reference, not a frozen feature
boundary; adjust or add UC descriptions when a separate need is justified and reviewed.
Existing route/test presence is evidence of implementation, NOT proof of complete
UC coverage.

## Execution boundaries

- Work on the existing feature/phase-3a-agent checkout; preserve pre-existing docs.
- No commit/push, FE edits, production migrations, or real payment mutations.
- Add contracts and backend tests with each implementation. Record mobile/device/UI
  acceptance separately; it must not be represented as backend test coverage.
- Use existing services, tenant guards, notification and sync publishers, and audit
  conventions. Preserve refresh/logout policy and paid-plan renewal decisions.
- Do not introduce a numbered UC merely for another tool/subflow of an existing UC.
  A genuinely separate actor goal may justify a new UC after its scope and FE/doc
  impact have been reviewed.

## Ordered completion queue

| Slice | UC | Required review / deliverable | State |
|---|---|---|---|
| Identity | 24 | Self-service profile update and immutable security fields | Backend verified; FE pending |
| Accounts | 03, 25 | Owner-managed workers; platform account lookup/status; live authorization, session/sync invalidation and audit | UC25 and UC03 backend verified; FE/offline acceptance pending |
| Work | 27, 28 | Standalone task assignment and explicit progress/completion, alongside schedule-derived tasks | Backend verified; FE/device acceptance pending |
| Agent | 11 | Reconcile all report-promised reads/actions with existing bounded tools; guarded drafts, confirmation, execution, failure/history | Bounded reads now include UC12 herd/health/feeding reports through owner-authorized services; guarded actions, history and planner failure verified. Live provider and FE/mobile acceptance pending |
| Notifications | 29 | Required event producers, recipient scope, preferences, delivery state, platform recipients | Backend source/recipient/preference reconciliation recorded; no approved platform-wide producer; FE acceptance pending |
| Audit | 41 | Consolidated required important platform events without leaking detailed farm data | Approved platform-event sources reconciled against 12 metadata sources; FE acceptance pending; no immutable-log claim |
| Subscription | 35–38 | Verify renewal/change/cancellation/downgrade and entitlement behavior against approved policy | UC37 cancellation/readback, V66 guard and activation lock-wait limit verified; queued paid-change overlap fixed and tested; FE and remaining entitlement review pending |
| Reports | 12, 39 | Verify farm and platform dashboard/export scope, not just existing finance routes | UC12 farm-report backend verified (84 focused tests; full Core 1,197 tests, 10 skipped); UC39 evidence covers regional aggregates and PDF/XLSX only. FE/dashboard acceptance and broader UC39 scope remain pending |
| Communications | 30–33 | Reconcile chat/support lifecycle against report; distinguish required behavior from optional realtime/attachments | Backend outcome coverage verified against BCKL; REST workflows cover the stated UC goals; no additional backend behavior established as required |
| Regression | 01–41 | Map spec → APIs/policies/persistence/tests; verify existing UCs as well as new work | Baseline crosswalk drafted in [backend coverage matrix](../../api/backend-uc-coverage-matrix.md); targeted semantic reviews and final end-to-end trace remain pending |

## Task 1 — UC24 profile

Spec: BCKL permits users to change permitted personal information. The current
schema contains displayName as personal profile data; username/email identify the
account and password/Passkey have separate secured workflows. Do not introduce
unrequested phone/avatar storage or an unverified recovery-email change.

Interface: PATCH /auth/me accepts only {displayName: string}, trimmed, nonblank,
at most 150 characters (existing DB bound), no control characters. Return existing
UserEnvelope with USER_PROFILE_UPDATED. Owner, worker and SUPER_ADMIN may edit
their own profile without X-Farm-Id; no arbitrary target ID or privilege fields.
Unknown fields are rejected, not silently applied. Reload/lock the current account
and recheck enabled status; do not merge a stale authentication entity.

Files: new auth/controller/ProfileController.java, auth/service/ProfileService.java,
auth/dto/UpdateProfileRequest.java; new ProfileIntegrationTest.java;
docs/api/openapi-core-v1.yaml and profile contract. Reuse UserRepository,
AuthService.toUserDto, existing errors/ApiResponse; no schema migration needed.

TDD: integration tests first, observe unsupported-route failure, implement, then
run focused and full Core regression. Cases: persistence + GET, all three roles,
no farm header, blank/null/oversized/control input, immutable field injection,
anonymous/disabled users, no change to another account or security/session state.

FE acceptance: render/save name, refresh/relogin persistence, Unicode name and
server validation, translated success/error messages. Backend HTTP/DB tests do
not claim these UI checks passed.

## Product decisions approved during execution

- UC37: cancellation takes effect at the end of the paid term, returns to the
  default plan, no refund. Reject cancellation when a paid renewal/plan change is
  pending, to preserve purchased entitlements.
- UC29: notify owners for unassigned schedules; HEALTH events use the severity
  already recorded in the business record, not new inferred disease thresholds.
- UC39: add platform regional PDF/XLSX export using the existing summary service;
  no detailed tenant data or cattle-sales revenue for SUPER_ADMIN.
- UC11: expand report-specified reads, explanatory responses and clarification,
  confirmed feeding/care/vaccination/reminder/sale-plan actions, safe trace of errors
  and refusals. This does not authorize arbitrary CRUD, payments, autonomous sales,
  definitive diagnosis or prescriptions.
- UC41: extend event coverage with safe payment/subscription/agent action metadata;
  do not expose conversations or tenant business payloads.

## Task 2 — UC25 account administration + account audit

Interface: GET /admin/users?query&enabled&page&size and GET /admin/users/{id}
return paginated account metadata only (id, username, email, displayName,
platformRole, enabled, version, createdAt). SUPER_ADMIN-only. No tenant business
details, credentials, session tokens or arbitrary role edits.

PATCH /admin/users/{id}/status accepts enabled (boolean), expectedVersion (integer),
reason (nonblank, max 500). Lock actor/target users in deterministic ID order,
recheck live administrator authority, reject disabling self, missing target,
unchanged state or stale version. Increment account version and token version;
revoke active refresh tokens transactionally so re-enabling cannot revive old
sessions. Do not modify farm memberships, owners or farm data. This is account
status administration, not a change to ordinary logout policy.

Audit: V56 adds user_status_audit_logs with actor/target/from/to/version/reason/time.
Extend platform audit union/allowlist with USER_STATUS, exposing metadata only.
Existing sync reads already lock/recheck live users; no new device/cursor policy
is introduced here.

TDD: PlatformAccountIntegrationTest tests lookup/paging privacy, non-admin denial,
disable→refresh/access rejection→enable→old-token rejection, audit, bad payload,
self-disable and optimistic concurrency. Add race/live-authority checks before
claiming the account slice complete. Focused then whole-Core regression.

FE pending: admin search/filter/detail, status confirmation and reason, stale
version reload, disabled-login handling. No administrative role-assignment UI.

## Progress / evidence

- Baseline: 0edc8ad, pre-existing documentation changes preserved.
- Docker test containers are running on PostgreSQL 55432 / Redis 16379.
- GitNexus AuthController impact returned no upstream symbols; index is stale,
  so this is not proof of absence. Task 1 uses a separate new controller/service
  and leaves existing authentication routes/signatures unchanged.
- SOFA read-only connection works; guidance reports update_available. Search did
  not supply evidence relevant enough to drive this implementation.
- Implementation, tests and final verification are not yet complete.
- UC24 initial RED: PATCH unsupported; GREEN 5/5. Extended authorization 2/2
  verifies owner/worker and rechecking disabled accounts despite cached entities.
- UC25 initial RED: all three missing-route cases; GREEN 3/3 plus concurrency 1/1.
  Concurrent administrators cannot disable each other using stale authentication.
- UC39 export: worker observed RED missing renderer/routes; focused GREEN 12/12.
- Combined focused run with Flyway explicitly enabled: 30 tests, one failure in
  the old V54→V55 migration test expecting latest version 55 after V56 was added.
- Ruling: pin the historical agent upgrade regression to its intended V55 target,
  rather than changing its expected latest version every migration. New V56 is
  verified by current account/audit integration tests with Flyway enabled.
- Worker's first combined run disabled Flyway, so its account errors were missing
  V56, not production failures. Superseded by the main run with migrations enabled.
- Independent read-only review found no evidenced P1/P2 issue in these slices.
  Fixed nullable platformRole enum in the FE contract (null is a real response,
  not a presentation choice). Broader full-41 completion remains pending.
- Review boundaries: no production snapshot upgrade, FE/device acceptance or
  throughput claims. In-flight requests admitted before revocation are not newly
  promised cancellable; status/profile paths recheck live rows at their locks.
- Full Core regression 2026-09-27, completed 19:21 local: Maven exit 0;
  **1013 tests, 0 failures, 0 errors, 10 skips**. PostgreSQL test 55432,
  Redis test 16379, Flyway enabled. Log: target/backend-completion-regression.log.
- Skipped: GeminiLiveSmokeTest (6), VisionFastApiSmokeTest (1),
  Phase1CDemoSeedTest (1), SyncRetentionIntegrationTest (2). These opt-in live/demo/
  retention checks are not represented as verified; UI/device acceptance remains
  separate. No live payment/provider call was intentionally enabled.
- OpenAPI parse/reference check: 31 documents, 1461 local refs, 141 root paths.
- Deleted exactly two synthetic account_race fixtures left by the worker's
  migration-disabled run; verified both IDs absent. No real account was deleted.
- Additional review verification: Maven exit 0, **6 tests passed** (account guard
  2, export capacity 1, renderer 3). Covers live demotion, no-op, paging/filter,
  old refresh token after reactivation, saturation and capacity release on query
  failure. Renderer test now uses direct imports instead of RED-only reflection.
  Log: target/backend-completion-review-checks.log. Production code unchanged
  since the full regression run; these tests are not throughput/stress proof.
- All three subagents used so far (scope reviewer, export worker, fresh reviewer)
  were closed after their results. No commit/push has been performed.

## Task 3 — UC37 end-of-term cancellation and lifecycle readback

Approved behavior: owner requests cancellation of the current finite paid term;
access remains unchanged until expiry, then the active default plan is enrolled.
No refund, no deletion of farm data, no cancellation of purchased future rights.

Contract: POST /farms/{farmId}/subscription/cancellation with Idempotency-Key and
exact {subscriptionId, expectedExpiresAt}; GET /farms/{farmId}/subscription/lifecycle
returns active subscription, scheduled paid changes and latest cancellation.
Owner-only with optional matching X-Farm-Id; reject stale basis and free/expired
subscriptions. Reuse command receipts and live farm authorization.

V57 persists cancellation intent with actor, subscription/expiry basis, scheduled,
applied or superseded status. Activation is retryable, bounded/keyset-paged and
serialized using the same farm lock as entitlement settlement. Check time again
after acquiring locks; missing default configuration rolls back for later retry.

Ruling: unresolved checkout also blocks cancellation, not only confirmed pending
payments, because its payment outcome is unknown. Expired never-dispatched local
orders do not block. Cost: owner may need reconciliation before cancellation.
Ruling: a later successfully applied payment supersedes pending cancellation,
preserving purchased rights. A new cancellation requires a fresh basis/key.
Cost: FE must show lifecycle after payment, not assume old cancellation remains.
Pre-flight: settlement and cancellation share farm lock; never lock settlement
rows while holding that lock (settlement worker acquires them first). Existing
paid-change activation must remain independent and pass its regressions.

TDD: HTTP missing-route RED, then persistence/idempotency/auth/BOLA/input guards,
pending payment/change conflict, premature/due/repeated activation, renewal
supersession and concurrent cancellation/settlement. Full Core regression follows.
Test migration applies only to the dedicated PostgreSQL test schema, never app DB.

### Task 3 evidence

- Boundary ruling: server-validated zero-paid terminal provider observation is
  resolved for cancellation only; do not rewrite the existing order lifecycle.
  Verified late payment for the exact cancelled basis grants a full paid period
  from recovery time when default or expired cancelled basis is current. This
  preserves purchased rights without replacing a different active paid plan.
  Cost: delayed provider confirmation shifts the paid term start to recovery.
- TDD: initial HTTP suite RED missing route (5 failures), then GREEN 7 tests.
  Renewal supersession RED SCHEDULED instead of SUPERSEDED, then GREEN with
  payment regression/concurrency. Boundary RED: terminal unpaid checkout blocked
  and payment after cancelled-term expiry rejected. Implementing these guards.
- Test setup ruling: payment dispatch uses REQUIRES_NEW; uncommitted fixtures are
  invisible to it. Switched new suite to committed UUID-scoped fixtures and
  explicit cleanup, not production transaction changes.
- First full Core run: 1033 tests, 0 failures/errors, 10 opt-in skips (before
  independent review fix below). Do not use this run as proof of the final fix.
- Independent reviewer found P1: PURCHASE prepared in expiry→default gap has
  null basis; payment application rejected the still-ACTIVE expired paid row,
  while cancellation waited for that payment. Regression RED reproduced exactly
  "The farm already has a paid subscription". Recovery now binds such PURCHASE
  only to the expired current row with its scheduled cancellation; it cannot
  replace another current paid entitlement. Final verification recorded below.
- Reviewer closed after read-only result; no second review dispatch.
- Final review minor (deferred): V57 terminal resolution CHECK accepts SQL NULL
  through UNKNOWN; production resolve/payment writers always provide the reason.
  Add explicit non-null terminal DB guard in a later additive migration.
- Final review minor (deferred): cancellation batch count is bounded, but no
  explicit per-farm lock-wait timeout; assess bounded waits/SKIP LOCKED before
  multi-instance load sign-off. No throughput guarantee is made.
- Review scope ruling: accepted cancellation/payment policies stand; broader
  UC41/FE/legacy payment lifecycle issues are not silently included in this slice.
  Remaining optional verification: >50 cancellation batches and controlled
  settlement-activation interleavings. Race test currently covers preparation
  versus cancellation and two activation workers, not every interleaving.

- UC37 behavior implemented and backend verified; FE acceptance and the two
  deferred hardening notes above remain. GitNexus class/method impact supplemented
  by direct caller inspection because its Java DI call graph is incomplete.
- Focused final verification after review fix: 40 tests passed (18 UC37 + 22
  settlement), 0 failures/errors/skips. Log: target/uc37-review-green.log.
- OpenAPI syntax/local-reference traversal passed: 32 documents, 1570 reference
  occurrences, 143 root paths. This is not a complete semantic OpenAPI validator.
- Final full Core run after the P1 fix, 2026-09-27 20:08 local: Maven exit 0;
  **1034 tests total, 1024 passed, 10 skipped, 0 failures, 0 errors**.
  PostgreSQL 55432 / Redis 16379, Flyway enabled, max context cache 4.
  Log: target/uc37-final-regression.log. Skips: GeminiLiveSmokeTest 6,
  VisionFastApiSmokeTest 1, Phase1CDemoSeedTest 1, SyncRetentionIntegrationTest 2.
  No real PayOS operation or FE/mobile acceptance is claimed.
- Final cleanup read-only check: cancel_test_users=0, cancel_test_farms=0,
  cancel_test_plans=0, V57=true in phase1b_verify_final. All test JVMs exited;
  reviewer Beauvoir closed. No commit/push, container deletion, password change,
  application-database migration or modification of unrelated user files.
- Next scoped implementation: UC29 owner reminders for unassigned schedules and
  health notifications based on recorded severity; no invented medical thresholds.

## Task 4 — UC29 owner notification producers (backend verified)

- Approved policy: notify owners about unassigned schedules; health severity comes
  from the saved record, never inferred temperature/AI thresholds.
- Passive IN_APP inbox only, using existing preferences and active farm/member/user
  checks. Owner recipients stay within the source farm; no admin or worker broadcast.
- Unassigned feeding/care/vaccination reminders reuse the inclusive existing lead
  window and farm lock. No overdue catch-up. Feeding recurs only within schedule
  dates, skips ACTIVE recorded occurrences. Care skips recorded completion.
  Vaccination requires selected PENDING/POSTPONED targets and retains the existing
  midnight representation of its date-only schedule (not a new medical time rule).
- Health creation emits HEALTH/HEALTH_RECORD in the same command transaction;
  SEVERE maps to HIGH, MILD/MODERATE to NORMAL. Content describes recorded severity,
  not a diagnosis, prescription, or inferred emergency. Replay must not duplicate.
- Additive V58 widens reminder resource constraint and adds health-event dedup.
  Preserve prior applied migrations and existing assigned WORK_TASK reminders.
- GitNexus impact: remindFarm -> WorkReminderScheduler.scan, createHealth ->
  HealthController.createHealth (seven indexed paths); LOW tool risk. Stale Java
  graph supplemented with source inspection, not treated as exhaustive.
- Verification: real PostgreSQL integration tests first; producer/preferences/
  health/work regressions, independent review, then full Core suite. FE must still
  validate navigation for new resource types, rendering and actual polling.
- TDD: initial fixture omitted NOT NULL preference fields (corrected in test).
  Valid RED: 7 tests, 6 assertion failures for absent notifications, 0 errors.
  Implementation GREEN: 64 focused tests, 0 failures/errors/skips, including
  migration with existing V17 data upgraded through V58. No applied migration edited.
- Fresh read-only reviewer Lovelace found no substantiated P1/P2; closed afterward.
  Explicit scope rulings: retain midnight/overdue behavior and quiet-hours inbox
  policy; no fallback for disabled-but-assigned worker (not unassigned), automatic
  source cancellation or historical notification retraction. FE navigation and
  production-scale load remain unverified; other completion slices remain separate.
- Expanded focused suite: 10/10 owner-notification tests passed, including DB
  savepoint rollback of health/receipt/reminder, worker-to-owner delivery with
  disabled recipient/channel checks, two concurrent farm-locked scans and fresh
  service/transaction replay. Log: target/uc29-boundaries.log.
- Docs: docs/api/uc29-owner-notifications.md; existing inbox OpenAPI gets only a
  resource-navigation description. JSON parse and local handoff links verified.
  This is not a new endpoint or a complete semantic OpenAPI validation claim.
- Final whole-Core regression 2026-09-27 20:36 local: Maven exit 0, 156 suites,
  **1044 total / 1034 passed / 10 skipped / 0 failures / 0 errors**. PostgreSQL
  55432, Redis 16379, test schema only. Log: target/uc29-full-regression.log.
  Opt-in skips: GeminiLiveSmokeTest 6, VisionFastApiSmokeTest 1,
  Phase1CDemoSeedTest 1, SyncRetentionIntegrationTest 2. Not live provider/FE proof.
- Cleanup verified: notice_users=0, notice_farms=0, V58=true in test schema;
  regression JVM exited and reviewer closed. No commit/push or app DB migration.
  Next implementation queue: UC27/28 standalone tasks and explicit progress,
  followed by remaining UC11/41 and cross-UC coverage checks.

## Task 5 — UC27/28 implementation-plan checkpoint

- User approved the conversational design: shared work_tasks, standalone lifecycle,
  owner management, worker own-assignment progress, source-derived completion only
  via actual business records; notification/audit/sync and conflict protection.
- Written specification:
  [UC27/28 lifecycle design](../specs/2026-09-27-uc27-28-work-lifecycle-design.md).
  User's subsequent Continue approves the written spec for planning.
- Implementation plan:
  [UC27/28 lifecycle implementation](2026-09-27-uc27-28-work-lifecycle-implementation.md).
  Five checkpoints: persistence/source writers, online commands, notifications/races,
  sync, and regression/handoff. Plan awaiting user review before implementation;
  preserve Native execution and one final independent reviewer.
- Current turn is documentation only: no production source edits, DB migration,
  test execution, commit/push, reviewer or background helper. Existing UC29 test
  evidence remains historical and is not claimed as UC27/28 verification.
- Spec self-review covered source completion vs direct completion, required
  assignee, optimistic versioning across source writers, replay authorization,
  sync invalidation/legacy event payloads and offline command ordering. Concrete
  acceptance tests listed; no unresolved placeholder used as an implementation rule.
- Plan self-review additionally checked generated source_type for reflection-based
  snapshots, strict PATCH field presence, all source-writer version increments,
  pre-replay assignment validation and unchanged hashes for existing sync operations.

## Remaining implementation (not claimed complete)

UC03 FE/mobile account acceptance; UC11 live-provider/FE acceptance and final
semantic reconciliation of bounded read/advice/clarification/confirmed-action coverage; UC29 FE acceptance (current backend sources reconciled; a future platform-wide
event requires a separate product decision);
UC41 FE acceptance and any separately designed immutable-log requirements; UC37 FE acceptance and broader entitlement review;
UC12 FE/dashboard acceptance and any broader UC39 platform-dashboard scope beyond
the verified regional aggregates. UC30–33 backend
outcome coverage was reconciled with BCKL on 2026-09-29: farm members can exchange
direct/group messages (UC30); members and platform admins can exchange support
messages (UC31); ticket creators can create, supplement, and track their requests
(UC32); and admins can classify, assign, process, reply, resolve, and close them
(UC33). Existing REST list/detail/history and ticket notifications support those
flows. BCKL does not require realtime transport, presence/read receipts, attachments,
full-text search, or conversation lifecycle controls; these remain optional product
enhancements, not backend completion blockers. No code change or fresh test run was
needed for this semantic checkpoint.

UC03 decision: owner creates only new FIELD_WORKER accounts; existing email or
username is rejected, never attached implicitly. Owner controls membership in
their own farm; employee manages global profile/password. The backend slice adds
paged list/detail, atomic create, versioned enable/disable, live tenant checks,
sync scope invalidation and farm-scoped audit. Six UC03 integration tests pass.
The full Core regression on the dedicated PostgreSQL 55432 and Redis 16379 test
services passed on 2026-09-28: 175 suites, 1,164 tests, 0 failures/errors, 10
opt-in skips. FE/mobile integration and offline cache clearing remain acceptance
work, not backend-proven.
- Test setup diagnosis: container initialization POSTGRES_PASSWORD is stale versus
  the DB role. Current workspace .env credential authenticated successfully via
  container network SCRAM. No password, container, or volume was changed.

## Task 6 — UC27/28 backend verification checkpoint

- V59 extends the existing work task table without replacing source IDs/FKs.
  Standalone create/edit/reassign/cancel, shared start/progress, source-only actual
  completion, owner/worker access checks, audit, notices and offline sync commands
  are implemented. FE handoff: [UC27/28](../../api/uc27-28-work-lifecycle.md).
- RED→GREEN covered migration, source reconciliation, HTTP validation/rights,
  reminders, concurrency and sync projections/push/replay. Focused run: 16 suites,
  131 tests, 0 failures/errors/skips. Full Core run: 163 suites, 1,071 tests,
  0 failures/errors, 10 opt-in skips (Gemini live 6, Vision FastAPI 1, demo seed 1,
  sync retention 2), Maven exit 0. Logs under `services/core-service/target/`.
- Independent read-only reviewer completed and was closed; two confirmed
  vaccination-source history errors were fixed with RED→GREEN tests (41 focused
  tests pass after fix). A real care-record/progress interleaving test covers both
  legal serial orders. Final full Core rerun: 163 suites, 1,074 tests, 0 failures,
  0 errors, 10 opt-in skips, Maven exit 0 (`target/uc27-28-verified-full.log`).
  Mobile SQLite/offline restart, two-device UI behavior, and FE navigation remain
  integration acceptance, not backend-proven.
- No commit/push. Other completion-queue slices remain open.

## Task 7 — UC41 platform audit metadata checkpoint

- The existing `GET /admin/audit-logs` projection now includes 12 allowlisted
  sources: the original platform events plus account status, payment and
  subscription milestones, and AI Agent action events. Only six metadata fields
  are returned; provider and automated milestones have `actorId: null`.
- Contract and FE notes: [UC41 handoff](../../api/uc41-platform-audit-completion.md)
  and [Platform Administration OpenAPI](../../api/openapi-platform-admin-v1.yaml).
- The deterministic numeric-UUID/privacy-filter regression was fixed separately
  during verification. The user-run `mvn -q test` on 2026-09-28 after the final
  reviewer fixes has 174 Surefire suites, 1,158 tests, 0 failures, 0 errors,
  and 10 opt-in skips. The injected ERROR lines in the log are expected test
  scenarios. No commit/push.
- This does not establish tamper-proof audit storage or complete source coverage
  across all 41 UC; both would require a separate scope decision/reconciliation.

## Task 8 — UC11 planner failure history checkpoint (2026-09-29)

- Provider/planner `SERVICE_UNAVAILABLE` on the read conversation route now returns a generic 503 and, while the actor remains authorized and PostgreSQL is available, persists one user/assistant exchange with server-owned `kind=FAILURE`. The provider's raw error, tool result and source references are not persisted or returned. A revoked membership cannot gain a failure-history write.
- V65 extends only the agent message-kind constraint. The Gemini intent decoder rejects `FAILURE` as model output; only Core may create it. Existing cross-farm and invalid-tool failures continue to store no messages. OpenAPI and UC11 FE handoff were updated.
- RED evidence: the new HTTP test exposed provider error text; the decoder test accepted model-supplied `FAILURE` before its guard. Initial full suite identified one old test asserting zero messages for all 503s; its cross-farm/invalid-tool assertions remain zero, and its provider-failure assertion now checks the safe exchange.
- Final full Core regression on PostgreSQL test 55432 / Redis test 16379: Maven exit 0, 176 reports, **1,171 tests, 0 failures, 0 errors, 10 opt-in skips**. No live Gemini, FE/mobile, production migration, commit or push is claimed. Remaining UC11 acceptance is live-provider language behavior and FE flow across READ/ADVICE/CLARIFICATION/UNSUPPORTED/FAILURE plus guarded action confirmation.

## Task 9 — UC11 report scope reconciliation after UC12 (2026-09-29)

- Added read-only `herd.report`, `health.report`, and `feeding.report` through the existing UC12 reporting services; service-level owner authorization remains the access boundary.
- `herd.report` exposes a current snapshot with at most 10 groups per dimension and explicit truncation metadata. Period reports require exact dates, retain the 366-day service limit, and expose at most 10 detail rows. Health notes and individual feed-log prices/notes are omitted from Agent projections.
- Updated Gemini schema/decoder, Agent/API contract, and UC11 design/coverage notes. No new endpoint, query path, role, or reporting calculation was added.
- TDD RED confirmed rejection for all three tools before wiring. Focused unit tests and `AgentFarmReportReadIntegrationTest` passed; this integration covers owner success, worker denial, over-wide periods, and field projection. Full Core regression against PostgreSQL test 55432 / Redis test 16379: Maven exit 0, 181 reports, **1,202 tests, 0 failures, 0 errors, 10 opt-in skips**. Live Gemini behavior and FE/mobile acceptance remain unverified. No commit/push.

## Task 10 — UC29/UC41 source reconciliation (2026-09-29)

- Mapped the existing UC29 producers to recipient scope and delivery conditions in `docs/api/uc29-owner-notifications.md`. The platform inbox supports a specific recipient but has no approved automatic platform event; FE acceptance remains separate.
- Mapped UC41's 12 approved metadata sources to their UC/event writers in `docs/api/uc41-platform-audit-completion.md`. Farm registration has no separate audit event; this is not an immutable or exhaustive activity log.
- Focused PostgreSQL/Redis regression: Maven exit 0; seven notification/audit suites, **52 tests, 0 failures, 0 errors, 0 skips**. No Java, SQL migration, endpoint or role changed in this reconciliation. No commit/push.
- The bounded V57 terminal cancellation `resolution=NULL` CHECK gap is handled by the later V66 checkpoint below; applied V57 remains unchanged.

## Task 11 — UC37 terminal cancellation DB guard (2026-09-29)

- Existing V57's combined CHECK can evaluate to SQL UNKNOWN for terminal rows with `resolution=NULL`; PostgreSQL accepts UNKNOWN in CHECK. No Java writer change was needed: current resolution paths supply explicit reasons.
- TDD RED: direct PostgreSQL update to `APPLIED` with null resolution was accepted; the new integration assertion failed as expected (1 test, 1 assertion failure, no setup error). V66 adds an explicit terminal-fields CHECK; the same test then passed for both `APPLIED` and `SUPERSEDED` invalid updates.
- Full Core regression against test PostgreSQL 55432 / Redis 16379: Maven exit 0, **181 reports, 1,203 tests, 0 failures, 0 errors, 10 opt-in skips**. No app/production DB migration, commit or push was performed.
- Deployment preflight for existing rows is documented in `docs/api/subscription-lifecycle.md`; inconsistent historical rows must be reviewed, not silently rewritten. FE acceptance and broader payment-provider tests remain separate.

## Task 12 — Subscription activation lock-wait bound (2026-09-29)

- The paid-change and cancellation activators now set PostgreSQL `lock_timeout` to one second inside each candidate transaction. A timeout rolls back that candidate; the scheduler continues and the next scan retries it. No owner API, payment settlement, database default or migration changed.
- TDD RED: each real-PostgreSQL lock-contention test timed out after four seconds before the fix. The two-farm paid-change test also reproduced RED with the timeout line removed; with the line restored, it applies the free farm in the same scan and the blocked farm on retry. The cancellation test verifies pending state under lock and application after release.
- Full Core regression against test PostgreSQL 55432 / Redis 16379: Maven exit 0, **181 reports, 1,205 tests, 0 failures, 0 errors, 10 opt-in skips**. One preceding full run failed only because the test invocation omitted `SPRING_DATASOURCE_PASSWORD` for `WorkTaskLifecycleMigrationTest`; the isolated migration test and rerun passed after supplying the test credentials.
- This bounds each lock acquisition, not total scan duration if many candidates are blocked. FE acceptance, live payment-provider testing and broader UC35–38 entitlement review remain separate. No app/production database migration, commit or push was performed.

## Task 13 — Sequential paid-change entitlement (2026-09-29)

- Review found that two verified CHANGE orders for one farm were both scheduled at the current paid expiry. The later activation could be blocked indefinitely, or a same-plan row could be marked APPLIED without granting its paid term.
- TDD RED: PostgreSQL integration test observed the second scheduled start equal to the first start, not its expiry. CHANGE settlement now appends after the last scheduled paid term; activation extends the active term when the next purchased term targets the same plan and starts exactly at its expiry.
- The regression test verifies two verified payments produce consecutive scheduled terms and an active expiry covering both after activation. Focused subscription suites and full Core regression passed: Maven exit 0, **181 reports, 1,206 tests, 0 failures, 0 errors, 10 opt-in skips** on PostgreSQL test 55432 / Redis test 16379.
- No app/production DB migration, commit or push was performed. FE acceptance, live PayOS settlement, and further UC35–38 edge-case review remain open.

## Task 14 — UC01–41 backend review and paid-plan regression (2026-09-29)

- Completed the bounded route/policy/persistence/test crosswalk for all 41 UC in
  [backend coverage matrix](../../api/backend-uc-coverage-matrix.md). Shared
  cattle/feeding/health/financial integration suites also cover UC16 and UC26;
  they do not need invented duplicate endpoints or a separate suite to exist.
- UC35–38 review exposed three actual backend edge cases. First, an un-cancelled
  expired ACTIVE paid row made a new PURCHASE prepare successfully but fail on
  payment application. Second, a purchased scheduled CHANGE due after expiry
  allowed a new PURCHASE before activation, risking competing paid terms. Third,
  admin could disable and edit a published offer with a pending order because the
  configuration guard only checked subscription history. Added RED→GREEN
  PostgreSQL integration tests; expiry handling, purchase preparation and offer
  history now preserve paid rights and order snapshots. The API contracts were
  aligned with these rules.
- Product choice: service-plan `features` and `limits` remain catalog metadata,
  not runtime entitlements/quotas in the current contract. This is intentional;
  do not present it as implemented quota enforcement.
- Focused subscription/catalog regressions passed. Full Core run on the existing
  PostgreSQL test port 55432 and Redis test port 16379 passed: Maven exit 0,
  **181 reports, 1,209 tests, 0 failures, 0 errors, 10 opt-in skips**. AI Service
  `.venv` unittest run passed **44/44**, including real ONNX inference. The first
  `uv run` invocation was blocked by sandbox access to the shared uv cache; the
  existing virtual environment provided a clean equivalent run.
- Outstanding acceptance is not disguised as backend completion: FE/mobile and
  real-device offline behavior, Core↔Vision/R2 HTTP wiring, live Gemini/PayOS,
  actual mail and Passkey clients, and production migration/deployment remain to
  be exercised. The user has additional concerns to raise before FE handoff.
  No commit, push or production database operation was performed.
