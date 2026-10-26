# Subscription Entitlement Enforcement Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans for Native implementation after plan approval, or superpowers:subagent-driven-development if the user selects that method. Steps use checkbox (`- [ ]`) syntax for tracking. Do not commit or push without a separate user request.

**Goal:** Enforce explicit AI capabilities and cattle/worker capacity without changing purchased rights retroactively or locking existing farm records and care work.

**Architecture:** Add a versioned policy alongside descriptive package metadata, immutable order snapshots and a farm-scoped paid-policy timeline. Reuse PostgreSQL farm-row serialization and existing authorization/idempotency boundaries; keep external AI calls outside quota transactions. Roll out with OFF, OBSERVE and ENFORCE modes, with validated commercial policies and reviewed legacy coverage required for ENFORCE.

**Tech Stack:** Existing Spring Boot 4.1.1, Java, JdbcTemplate/JPA, PostgreSQL/Flyway, Jackson 3 for new policy JSON, existing Redis rate limits and test infrastructure. No new billing provider, AI SDK, queue, database extension or framework dependency.

**Spec:** `docs/superpowers/specs/2026-09-30-subscription-entitlement-enforcement-design.md` (approved 2026-09-30).

**Status:** Native implementation complete; Tasks 1–8 verified on 2026-10-01. Final Core regression: 214 suites, 1440 tests, zero failures/errors, 10 conditional skips (live Gemini/Vision, optional demo seed and retention benchmarks). Clean/package succeeded; packaged Spring Boot remains 4.1.1. Compose dev/prod config validated using public example/placeholders only; 35 API documents parsed with 1655 local references resolved. Independent final review found one admitted-draft completion defect; both planner outcomes were reproduced RED and fixed GREEN, with 91 focused Agent/entitlement tests plus the final full regression. Existing reads/care/decrease, successful replay, finite purchased legacy coverage and admitted work remain protected; new operations recheck current rights. Rollout supplies explicit INSPECT/REVIEW and fail-closed ENFORCE readiness, with OFF/NONE defaults. No production rollout, live dev migration, enforcement activation, commercial quota selection, commit or push has occurred. FE/mobile integration and operator policy/activation review remain separate gates. Six owned entitlement test schemas were removed after JVM exit, reviewer closed, containers/volumes preserved. The ignored task ledger is `.superpowers/sdd/2026-09-30-subscription-entitlement-enforcement/progress.md`.

## Global Constraints

- Preserve all existing dirty changes, historical migration checksums, `.env`, payment credentials, model files and the current branch. No database reset, live provider calls, commit or push.
- `features`/`limits` stay descriptive and backward compatible; only the new typed policy authorizes package capabilities/capacity. This approved feature supersedes the earlier metadata-only decision for enforcement, not the historical meaning of those response fields.
- `schemaVersion: 1`; capabilities exactly `AI_AGENT` and `AI_VISION`; quotas exactly `activeCattle` and `workerSeats`. Explicit null means unlimited; zero means no new capacity; missing keys/policy are not unlimited.
- Count nondeleted ACTIVE cattle, excluding SOLD/EXITED. Count unique FIELD_WORKER memberships with either an enabled account and ACTIVE membership or an ACTIVE membership with a valid PENDING invitation. The owner is excluded; membership ACTIVE alone does not prove an invitation was accepted.
- Keep ordinary reads, exports, feeding, growth, care, vaccination, health, sales/exits, and capacity-reducing operations available under existing authorization. Do not delete records or disable users to satisfy a smaller quota.
- Preserve all already-paid periods, prepaid extensions, paid scheduled changes and legacy dispatched checkout outcomes. Unknown or inconsistent paid coverage blocks activation, never silently shortens purchased time.
- Retain existing VND/no-proration/paid-change-at-term-end rules, verified PayOS settlement, refresh-token semantics and AI technical safeguards. No monthly AI metering or automatic overage charge.
- Use top-level Java imports. New policy JSON uses `tools.jackson` through a dedicated codec; do not migrate existing Jackson 2 payment/receipt adapters as an unrelated refactor.
- Before each existing-symbol edit, run GitNexus upstream impact for repo `smart-cattle`; report HIGH/CRITICAL before proceeding. Verify against source because the index does not describe all current uncommitted email changes. No symbol edits occur while writing this plan.
- Serialize Maven runs. Reuse existing test PostgreSQL 55432/Redis 16379 only after read-only confirmation; use the established isolated test schema/database settings, never change the dev database or create containers without authorization.

## Review Focus

1. Same-plan renewal extends a single subscription row today: a new policy must not overwrite the still-running period (Task 3).
2. Invitation acceptance currently locks the invitation first: adding farm serialization must not create a farm/invitation/user deadlock (Task 6).
3. Legacy paid coverage includes delayed settlements and future changes, not just the displayed active expiry (Task 4).
4. A scheduler arriving late or exactly at an expiry must not extend paid access or erase a valid scheduled term (Task 3).
5. A successful command retried after downgrade must return its existing authorized receipt, not consume capacity or execute again (Tasks 5–7).

## File Map and Shared Interfaces

Paths below are relative to the workspace. Let `MAIN = services/core-service/src/main/java/com/smartcattle/core_service`, `TEST = services/core-service/src/test/java/com/smartcattle/core_service`, and `MIG = services/core-service/src/main/resources/db/migration`. Braced lists enumerate files in that directory, not wildcards to edit.

- New package `MAIN/domain/subscription/entitlement/`: typed contracts/codec, policy administration, paid-term repository/resolver, usage/guard, legacy review and rollout validation. Keep these responsibilities in separate classes listed in the tasks.
- Existing billing files: `domain/subscription/{service,repository}`; policy columns are additive to orders, while paid-period intervals live separately from the current subscription row.
- Existing mutation boundaries: `CattleService`, `FarmWorkerService`, `FarmWorkerInvitationService`; no generic package check in `CattleCommandGuard` that would block all care commands.
- Existing AI boundaries: `AgentConversationService`, `AgentActionDraftService`, `AgentActionProposalService`, `AgentActionExecutionTx`, `DiagnosisService`.
- FE contracts: catalog/admin/orders plus a new effective-entitlement API and handoff document; demo web/mobile remains untouched.

Shared Java types are nested public types in `EntitlementDtos`, imported explicitly by consumers:

```java
enum Capability { AI_AGENT, AI_VISION }
enum Capacity { ACTIVE_CATTLE, WORKER_SEATS }
enum PolicyState { EXPLICIT, LEGACY_COMPAT, UNCONFIGURED }
enum EnforcementMode { OFF, OBSERVE, ENFORCE }
record PolicyLimits(Long activeCattle, Long workerSeats) {}
record EntitlementPolicy(int schemaVersion, Set<Capability> capabilities, PolicyLimits limits) {}
record PolicySnapshot(UUID planId, long policyRevision, EntitlementPolicy policy) {}
record EffectivePolicy(UUID farmId, UUID planId, PolicyState state,
        PolicySnapshot snapshot, Instant effectiveAt, Instant expiresAt) {}
record CapacityUsage(long activeCattle, long workerSeats) {}
record PolicyUpdate(long expectedVersion, EntitlementPolicy policy) {}
record PlanPolicyView(UUID planId, long planVersion, long policyRevision,
        PolicyState state, EntitlementPolicy policy) {}
record EntitlementView(EffectivePolicy effective, CapacityUsage usage, EnforcementMode mode) {}
record CoverageIssue(UUID farmId, UUID orderId, String reason) {}
record LegacyCoverageReport(Instant cutoff, long termCount, long dispatchedOrderCount,
        List<CoverageIssue> blockers) {}
record ReadinessReport(boolean ready, List<CoverageIssue> blockers) {}
```

Reference signatures below omit access modifiers/annotations only for brevity. Declare these types with normal imports. JSON missing quota keys must be distinguished from explicit null before binding to the nullable Java fields.

## Task 1: Typed Policy and Additive Storage

**Files:** Create `MAIN/domain/subscription/entitlement/{EntitlementDtos,EntitlementPolicyCodec,SubscriptionPolicyProperties}.java`; `MIG/V72__subscription_entitlement_policy.sql`; `TEST/domain/subscription/entitlement/{EntitlementPolicyCodecTest,EntitlementPolicyMigrationIntegrationTest}.java`. V72 is the next number at planning time; recheck immediately before creation.

**Interfaces:** `EntitlementPolicyCodec.decode(String) -> EntitlementPolicy`, `encode(EntitlementPolicy) -> String`, `validate(EntitlementPolicy) -> void`; `SubscriptionPolicyProperties.mode() -> EnforcementMode` from `app.subscription.entitlements.mode`, default OFF.

- [x] Write failing codec tests: schema 1 with both explicit-null limits passes; zero passes; absent key, negative/fractional/out-of-range quota, unknown/duplicate key or capability, schema 2, null capability list and malformed JSON fail. Small quotas in tests are fixtures, not default commercial values.

  Pin `missingLimitIsNotUnlimited` with `assertThatThrownBy(() -> codec.decode("{\"schemaVersion\":1,\"capabilities\":[],\"limits\":{\"activeCattle\":null}}"))`; pin `explicitUnlimitedIsValid` with `assertThat(codec.decode("{\"schemaVersion\":1,\"capabilities\":[],\"limits\":{\"activeCattle\":null,\"workerSeats\":null}}").limits().activeCattle()).isNull()`. Invalid input must raise AppException with INVALID_INPUT, not silently normalize.
- [x] Run `mvn -q "-Dtest=EntitlementPolicyCodecTest" test` in `services/core-service`; capture RED, implement the strict Jackson 3 codec/contracts, rerun for zero failures.
- [x] Add a migration test upgrading through V71 and preserving its data/checksums. Create policy columns on `service_plans` (`entitlement_policy` nullable JSONB, `entitlement_policy_revision` BIGINT default 0); `subscription_orders.entitlement_policy_snapshot`, `.entitlement_policy_revision`, `.entitlement_policy_origin`; and `farm_entitlement_terms(id,farm_id,service_plan_id,subscription_id,source_order_id,effective_at,expires_at,policy_snapshot,policy_revision,policy_origin)`. Term subscription/order references are nullable; explicit terms require policy/revision, legacy terms carry no invented snapshot. Add singleton `subscription_entitlement_rollout(id,migration_cutoff,legacy_reviewed)`; row id=1, cutoff set once at migration time, reviewed=false. Do not backfill guessed policy values.
- [x] Add DB checks for supported policy shape, explicit quota keys, integer/null nonnegative limits, policy/origin consistency and positive interval length. Add unique source-order and farm/time indexes plus tenant-consistent references where existing composite keys permit. No `btree_gist` dependency: application farm locks enforce nonoverlapping paid intervals and tests pin that invariant.
- [x] Run `mvn -q "-Dtest=EntitlementPolicyCodecTest,EntitlementPolicyMigrationIntegrationTest" test`; require GREEN for fresh and V71-upgrade schemas. Review only this slice; record a proposed commit boundary, do not commit.

## Task 2: Policy Administration and New-Offer Safety

**Files:** Create `MAIN/domain/subscription/entitlement/{PlanPolicyRepository,PlanPolicyService,PlanPolicyController}.java`; modify `MAIN/domain/subscription/{controller/ServicePlanCatalogController,service/ServicePlanCatalogService,repository/ServicePlanCatalogRepository,service/ServicePlanAdminService,repository/ServicePlanAdminRepository}.java` and relevant catalog/admin DTOs; test `TEST/PlanPolicyAdminIntegrationTest.java`.

**Interfaces:** `PlanPolicyService.get(UUID planId) -> PlanPolicyView`; `update(UUID planId, PolicyUpdate request) -> PlanPolicyView`; `PlanPolicyRepository.requireSnapshot(UUID planId) -> PolicySnapshot` within the caller's catalog lock. GET/PUT `/admin/service-plans/{id}/policy`, SUPER_ADMIN only, wrapped in `ApiResponse`.

- [x] Write RED HTTP/integration tests for unauthorized/worker/owner access, unknown plan, stale expectedVersion, invalid policy, independent default-plan policy editing, and audit before/after. Policy editing must not modify default price or relax existing marketing edit restrictions.

  Pin `nonAdminCannotReadOrWritePolicy` with MockMvc `status().isUnauthorized()` for anonymous and `status().isForbidden()` for owner/worker. Pin `staleVersionDoesNotWritePolicyOrAudit` with `status().isConflict()` and unchanged policy/audit counts.
- [x] Run `mvn -q "-Dtest=PlanPolicyAdminIntegrationTest" test`; capture RED.
- [x] Implement plan-row lock, optimistic version check, strict validation, increment both catalog version and policy revision, and existing `service_plan_audit_logs` audit. Allow policy changes for subscribed plans; existing snapshots remain immutable. Prevent new publication without explicit valid policy. Keep an existing unconfigured offer visible but expose `purchasable=false` and policy state; it cannot be newly purchased until configured.
- [x] Add additive policy/revision/purchasable fields to catalog/admin responses without reinterpreting the old `features`/`limits` fields. Verify a policy-only edit invalidates a stale FE plan version and does not affect current purchased rights.
- [x] Rerun this suite plus existing `ServicePlan*Test` suites discovered in the repository; require GREEN. Review the slice; no commit.

## Task 3: Purchased Policy Timeline and Runtime Resolver

**Files:** Create `MAIN/domain/subscription/entitlement/{EntitlementTermRepository,EntitlementResolver}.java`; modify `MAIN/domain/subscription/{service/SubscriptionOrderService,repository/SubscriptionOrderRepository,repository/PaymentSettlementRepository,service/SubscriptionEntitlementService,service/SubscriptionChangeActivationService,service/SubscriptionCancellationActivationService}.java` and order DTO mapping; test `TEST/EntitlementTimelineIntegrationTest.java`.

**Interfaces:** `EntitlementTermRepository.append(UUID farm, UUID subscription, UUID order, PolicySnapshot policy, Instant start, Instant end) -> void` and `shiftScheduled(UUID farm, Duration extension) -> void`; `EntitlementResolver.resolve(UUID farm, Instant at) -> EffectivePolicy`. Append is idempotent by source order and requires the existing farm lock/transaction.

- [x] Write RED tests with explicit policy A for `[2026-10-01T00:00:00Z,2026-11-01T00:00:00Z)` and renewal policy B for the next month: A applies one microsecond before boundary, B at boundary; editing catalog to C changes neither. Test adjacent same-plan changes, queued different-plan changes, cancellation, late activation, renewal shifting paid scheduled periods, settlement replay and rollback.

  Pin `renewalDoesNotReplaceRunningPolicy`: `assertThat(resolver.resolve(farm, Instant.parse("2026-10-31T23:59:59.999999Z")).snapshot()).isEqualTo(policyA)` and `assertThat(resolver.resolve(farm, Instant.parse("2026-11-01T00:00:00Z")).snapshot()).isEqualTo(policyB)` with A/B defined by the explicit fixture snapshots.
- [x] Run `mvn -q "-Dtest=EntitlementTimelineIntegrationTest" test`; capture RED.
- [x] In prepare, return authorized matching idempotent order before checking current catalog policy; for a new order snapshot the selected valid policy/revision under the existing farm-then-catalog lock. Persist snapshot in separate columns and map it through pending settlement; never reread mutable catalog policy to grant a purchased term.
- [x] In verified settlement, append a PURCHASE/RENEW/CHANGE interval using the exact existing purchased-time calculation. Renew appends after the old expiry rather than replacing a running policy, even though the existing subscription expiry is extended. Shift corresponding future timeline intervals whenever existing scheduled changes shift. Handle late-payment cancellation recovery with a full purchased interval starting at the actual recovery time. Keep ledger, subscription mutation, settlement application and email enqueue in the same existing transaction.
- [x] Resolve the unique applicable paid interval by server time using half-open bounds; a due verified scheduled term is effective even if its activation scheduler is late. Otherwise resolve the configured default policy, not stale ACTIVE paid status. Reject overlapping/malformed explicit intervals as unavailable; never choose an arbitrary row or silently default over unresolved corruption.
- [x] Rerun timeline tests plus `PaymentSettlementIntegrationTest,SubscriptionOrderIntegrationTest,SubscriptionCancellationIntegrationTest`; require GREEN, including no duplicate purchase/email on replay. Review the slice; no commit.

  Create `TEST/EntitlementTestFixtures.java` for explicit test-only policy setup and owned timeline cleanup. Update the affected existing subscription/admin fixtures and teardown order to account for new protected timeline FKs; keep historical migration tests on their historical schema versions. Do not seed production quota values or make production missing-policy behavior permissive just to pass old tests.

## Task 4: Legacy Coverage Inventory and Activation Readiness

**Files:** Create `MAIN/domain/subscription/entitlement/{LegacyEntitlementReviewService,EntitlementReadinessService}.java`; test `TEST/LegacyEntitlementCoverageIntegrationTest.java`; modify snapshot/origin adapters from Tasks 1/3 and default enrollment only where required.

**Interfaces:** `LegacyEntitlementReviewService.inspect() -> LegacyCoverageReport`; `EntitlementReadinessService.validate() -> ReadinessReport`. Define these records in `EntitlementDtos`: report contains counts, blocking farm/order IDs, cutoff and reasons, never credentials/tokens. Internal reviewed backfill runs through existing schema migration/startup conventions against captured pre-cutoff rows, not a public tenant mutation API.

- [x] Write RED fixtures for active legacy finite paid term including folded renewals, paid scheduled changes, pre-cutoff provider-dispatched unresolved order, already verified retryable settlement, missing/indefinite/overlapping coverage, unconfigured default and old never-dispatched PREPARED order.

  Pin `legacyExpiryDoesNotGainAnotherTerm`: at the stored boundary `assertThat(resolver.resolve(farm, paidExpiry).state()).isEqualTo(PolicyState.EXPLICIT)` with a configured default fixture. Pin `ambiguousCoverageBlocksReadiness`: `assertThat(readiness.validate().ready()).isFalse()` and assert the blocking farm/order IDs are present.
- [x] Run `mvn -q "-Dtest=LegacyEntitlementCoverageIntegrationTest" test`; capture RED.
- [x] Inventory and represent existing known paid ranges as audited LEGACY_COMPAT intervals with no fabricated numeric policy. Capture pre-cutoff dispatched orders so a later verified payment receives legacy purchased coverage once; never discard a paid settlement because policy is missing. Expire never-dispatched old PREPARED orders locally so they cannot sell an undefined new policy; preserve dispatched reconciliation. Do not grant legacy mode merely because a new snapshot is missing.
- [x] Block readiness for ambiguous paid coverage or explicit snapshots, indefinite legacy paid terms, missing default policy and unconfigured currently offered policies. Mark the cutoff review complete only after report/coverage reconciliation succeeds. Repeated startup/backfill must not extend coverage, reclassify post-cutoff orders or duplicate intervals.
- [x] Test that legacy access expires at its own purchased boundary and then resolves explicit scheduled/default policy. New post-cutoff renewals require a new explicit offer; previously bought future coverage stays protected. Default enrollment in OFF/OBSERVE preserves current onboarding behavior; ENFORCE can start only with a configured default.
- [x] Rerun the suite plus migration/timeline suites; require GREEN. Review a non-sensitive dry-run report before any real-environment activation. No live dev DB migration or quota choice in this task.

## Task 5: Atomic Cattle Capacity and Shared Guard

**Files:** Create `MAIN/domain/subscription/entitlement/{EntitlementUsageRepository,SubscriptionFeatureGuard}.java`; modify `MAIN/domain/cattle/service/CattleService.java` and `MAIN/common/exception/ErrorCode.java`; test `TEST/CattleEntitlementIntegrationTest.java`.

**Interfaces:** `EntitlementUsageRepository.count(UUID farm, Instant at) -> CapacityUsage`; `SubscriptionFeatureGuard.requireCapability(UUID farm, Capability capability) -> void`; `requireIncrease(UUID farm, Capacity capacity, long delta) -> void` (MANDATORY transaction, farm lock held, delta nonnegative); guards honor the configured mode. Errors: `FEATURE_NOT_INCLUDED` HTTP403, `SUBSCRIPTION_LIMIT_EXCEEDED` HTTP409, `SUBSCRIPTION_POLICY_UNAVAILABLE` HTTP503.

- [x] Write RED tests with fixture quota 1: two concurrent creates yield exactly one success/one quota error; rejected create leaves no cattle, intake expense, membership history, sync change or command receipt. Existing success replay after lowering quota to zero returns the original receipt without another insert; mismatched idempotency payload still conflicts.

  Pin `twoCreatesCannotUseLastSlotTwice`: `assertThat(httpStatuses).containsExactlyInAnyOrder(201,409)` and `assertThat(usage.count(farm, at).activeCattle()).isEqualTo(1)`. Pin guard tests for negative delta (INVALID_INPUT), zero delta (allowed even over capacity), and Long.MAX_VALUE quota/delta without overflowing addition.
- [x] Run `mvn -q "-Dtest=CattleEntitlementIntegrationTest" test`; capture RED.
- [x] Implement farm-scoped count of nondeleted ACTIVE cattle and a positive-delta check inside the existing `CattleService.create` command action, after authorized receipt lookup and before inserting/allocating side effects. Same lock covers count and insert; do not gate every CattleCommandGuard command. LEGACY_COMPAT preserves existing behavior within its reviewed interval, not beyond it.
- [x] Test SOLD/EXITED histories do not occupy capacity, over-capacity farms can edit/read/record care and reduce usage, cross-tenant IDs never reveal another farm's policy/usage, and OFF/OBSERVE do not reject. Audit current writer inventory: source presently has one cattle-create service, no sync/import/cattle-create Agent tool. Do not add those features; require any future positive-capacity writer to use this boundary.
- [x] Rerun cattle lifecycle/exit/sale and sync suites with the new suite; require GREEN. Review the slice; no commit.

## Task 6: Worker Reservations and Safe Invitation Lock Order

**Files:** Modify `MAIN/domain/farm/{service/FarmWorkerService,service/FarmWorkerInvitationService,repository/FarmWorkerInvitationRepository}.java` and Task 5 usage repository; test `TEST/WorkerEntitlementIntegrationTest.java`.

**Interfaces:** Retain create/changeStatus/issue/resend/accept signatures. Add `FarmWorkerInvitationRepository.findPendingByTokenHash(String hash) -> Invitation` for a nonlocking farm lookup; keep locking reread and token/state verification. A worker seat is a distinct membership qualifying by enabled-active worker OR valid pending invitation, not their sum.

**Writer inventory adjustment:** The platform account status API also writes `users.enabled` through SQL. Its enable operation must use the same positive worker-seat guard after authorization, and ordered worker-farm locks must precede its existing ordered actor/target user locks. Keep disablement, owner-only accounts and already-reserved activation capacity-neutral. Verify unchanged token revocation/version/audit on successful changes and no mutation on quota rejection. This closes a tested alternate writer rather than adding a new account-management feature.

- [x] Write RED tests for last-seat concurrent creates, owner excluded, pending user counted once, acceptance capacity-neutral, resend capacity-neutral while valid, expired invite frees capacity without waiting for cleanup, resend after expiry needs a new available seat, disabled membership releases seat and reactivation requires positive capacity if not already reserved.

  Pin `acceptingReservedInviteDoesNotAddSeat`: `assertThat(usage.count(farm, afterAccept).workerSeats()).isEqualTo(1)` after a one-seat invitation fixture. Pin `expiredInviteFreesSeatWithoutScheduler`: the same count equals 0 after its token expiry while membership remains ACTIVE and the account disabled.
- [x] Run `mvn -q "-Dtest=WorkerEntitlementIntegrationTest" test`; capture RED.
- [x] Put positive-delta checks after FarmWorkerService's existing farm lock and before account/membership/email creation; rejected creation rolls back all three. Compute before/after seat eligibility for status changes so an unaccepted membership with no valid invitation is not counted as an enabled worker.
- [x] Rework invitation acceptance to nonlocking hash lookup, farm-row lock without relying on worker authentication, membership/user validation and locking invitation reread in one documented consistent order. Do not call owner-only `guard.lock` from public token acceptance. Recheck expiry with fresh time after waiting. Align resend/issue and any cleanup row locking that would invert this order; global cleanup must not hold one farm's lock while waiting on another.
- [x] Add bounded concurrent accept/resend/disable/cleanup/downgrade tests, including a valid reserved invitation accepted after a smaller policy becomes effective. Expired/revoked invitation cannot regain a seat through replay. Assert invitation/email/token/account security contracts unchanged.
- [x] Rerun existing farm worker/invitation/email suites plus the new suite; require GREEN. Review the slice; no commit.

## Task 7: AI Capability Gates Without History Locks

**Files:** Modify `MAIN/domain/agent/{AgentConversationService,AgentActionDraftService,AgentActionProposalService,AgentActionExecutionTx}.java`, `MAIN/domain/diagnosis/DiagnosisService.java`; test `TEST/AiEntitlementIntegrationTest.java`.

**Interfaces:** Use Task 5 `requireCapability` after ordinary tenant/ownership authorization. Gate new conversation creation/message inference, draft inference, new proposals/confirmation and first execution with AI_AGENT; gate diagnosis preview with AI_VISION. History reads, rejection, existing successful execution replay and saving an already-produced valid preview do not require a new AI run.

- [x] Write RED tests for missing capability: message/draft/preview returns FEATURE_NOT_INCLUDED and mocked Gemini/Vision/R2 receives no external call; owner versus worker tool roles and cross-tenant access still reject independently. Existing conversations/proposals/diagnosis history remain readable after downgrade.

  Pin `deniedVisionDoesNotUploadOrInfer`: MockMvc `status().isForbidden()`, `jsonPath("$.code").value("FEATURE_NOT_INCLUDED")`, `verifyNoInteractions(vision, storage)`. Pin `succeededExecutionReplaySurvivesDowngrade` with the same result resource ID and unchanged domain/audit execution count.
- [x] Run `mvn -q "-Dtest=AiEntitlementIntegrationTest" test`; capture RED.
- [x] Insert capability gates only at mutating/execution boundaries, not shared `actor`/`owner` helpers also used by history/rejection. In execute, return an authorized SUCCEEDED result before a new capability check; new execution checks current policy before domain mutation. Maintain existing confirmation/expiry/role checks and idempotent result handling.
- [x] Test downgrade between proposal confirmation and execution blocks first execution but direct care remains usable. A valid existing diagnosis preview can still save without a new inference; expired preview/state checks remain enforced. A provider call already admitted before expiry may finish: do not hold a DB farm lock during the network call or claim instantaneous cancellation of in-flight work; the next call must re-resolve current policy.
- [x] Add tests for global AI/actions disabled, malformed images, rate limits, service bypass attempts and OFF/OBSERVE behavior. Preserve all Vision byte/pixel/NaN safeguards and Agent safe-tool registry; no new provider SDK, monthly budget or billing claims.
- [x] Rerun the new suite and existing Agent*/Diagnosis* suites; require GREEN, no live provider requests. Review the slice; no commit.

## Task 8: FE Contract, Rollout Configuration and Final Regression

**Files:** Create `MAIN/domain/subscription/entitlement/{EntitlementReadService,EntitlementController}.java`, `docs/api/openapi-subscription-entitlements-v1.yaml`, `docs/api/subscription-entitlements-handoff.md`, `TEST/EntitlementReadIntegrationTest.java`, `TEST/EntitlementRolloutIntegrationTest.java`; modify `.env.example`, `infrastructure/docker/docker-compose.{dev,prod}.yml`, `services/core-service/src/main/resources/application.yaml`, `docs/api/{README,api-contract-decisions}.md`, and `docs/api/{openapi-core-v1,openapi-service-plan-admin-v1,openapi-service-plan-catalog-v1,openapi-subscription-orders-v1}.yaml`.

**Interfaces:** `EntitlementReadService.get(UUID farmId) -> EntitlementView`; GET `/farms/{farmId}/subscription/entitlements` (context path supplies `/api/v1`), active farm members, optional X-Farm-Id must match route. Return aggregate counts/policy/state/mode/effective time only; no other tenant, worker identity or billing credential. Add `SUBSCRIPTION_ENTITLEMENTS_MODE=off` mapped explicitly into both Compose Core environments.

- [x] Write RED tests for envelope/HTTP codes, owner/worker entitlement lookup, mismatched header, BOLA, unconfigured policy state and legacy disclosure. Invalid mode fails binding; ENFORCE startup fails readiness if default/offer/legacy checks are incomplete; OFF/OBSERVE start without inventing policies.

  Pin `otherFarmCannotReadEntitlements` with `status().isForbidden()` and no foreign policy/counts in the response; pin `observeDoesNotClaimEnforcement` with `jsonPath("$.data.mode").value("OBSERVE")`. Guards revalidate the effective farm policy when admitting protected work so post-startup corruption does not become implicit unlimited access; do not rerun a repository-wide readiness scan on every request.
- [x] Run `mvn -q "-Dtest=EntitlementReadIntegrationTest,EntitlementRolloutIntegrationTest" test`; capture RED, implement endpoints/readiness integration and rerun GREEN. OBSERVE records bounded aggregate would-deny counts, no prompt/token/PII/high-cardinality log payload, and performs no commercial blocking. New-offer validation remains mandatory independently of runtime guard mode.
- [x] Update canonical and modular OpenAPI for policy management, purchasable offer flags, purchased policy snapshots, effective entitlements and 403/409/503 codes. Document legacy expiry, owner-excluded seats, exact invitation reservations, no hidden monthly AI quota and no deletion on downgrade. Separate computed `purchasable` from paid history validity. Do not change demo FE.
- [x] Run focused suites, `mvn -q test`, and `mvn -q clean -DskipTests package` serially; inspect exit codes and Surefire XML for actual totals/failures/skips. Validate Compose config using process-only dummy values plus `.env.example`, never print/read real `.env` or mutate containers. Run `git diff --check`; check new untracked files separately.
- [x] Self-review policy/order/timeline/lock invariants and request one independent final review if an agent is available; explicitly close V1 agents when finished (V2 lifecycle follows available tools). No persistent helpers or polling processes. Record backend results and FE/mobile tests still outstanding: usage UI, error copy, invite links, downgrade UX and live offline retry.
- [x] Final activation checklist: operator-configured default/all offered policies; reviewed legacy report; old unpaid preparation resolved; nonblocking observations reviewed; test regression green; FE contract review; then operator explicitly enables ENFORCE. Reverting mode to OBSERVE/OFF is an emergency guard rollback, not permission to rewrite/delete purchased snapshots or bypass payment verification. This task supplies the readiness mechanism, not authority to enable production.

## Execution and Commit Boundaries

Recommended order: 1 → 2 → 3 → 4 → 5 → 6 → 7 → 8. Native implementation avoids parallel edits to shared billing/lock interfaces. A final reviewer can review without modifying files.

Suggested review/commit groups, only when the user later requests commits: (1) policy/storage/admin; (2) purchased timeline/legacy compatibility; (3) capacity/invitations; (4) AI gates/FE contract/rollout. Run GitNexus `detect_changes` before each requested commit and stage only these approved feature files; existing email/audit/AI cleanup changes may overlap and must be separated by reviewed hunks rather than committed accidentally.

Implementation may complete with OFF/OBSERVE while operator quota values are pending. Report that state as **implemented, enforcement not activated**, never as commercial policy fully validated or FE-integrated. The plan review/selected execution method is the next gate; actual quota values and deployment activation are separate decisions.
