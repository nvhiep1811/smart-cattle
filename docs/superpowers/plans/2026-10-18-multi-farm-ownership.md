# Multi-Farm Ownership Implementation Plan

> **For agentic workers:** Use Superpowers executing-plans (native) with ECC
> Spring TDD. No automatic commits, pushes, merges, new worktrees or production activation.

**Goal:** Allow an existing verified Owner to create additional isolated farms,
with a configurable ownership cap, atomic default enrollment and durable replay.

**Architecture:** Add a focused farm-creation module behind the existing tenant
guard and Redis throttle. Keep existing listing/auth/subscription/AI/MCP modules;
prove their same-owner multi-farm boundaries rather than duplicating them.

**Tech Stack:** Existing Boot 4.1.1, Java 21, JPA/JDBC, Flyway, PostgreSQL and Redis.

**Spec:** [Approved scope and design](../specs/2026-10-18-multi-farm-ownership-design.md).

## Global constraints

- Preserve existing dirty documentation/skills; `.env` and operator keys remain unread.
- Owner cap default 5, includes non-active farms/owner memberships; no retroactive deletion.
- Keep one Owner per farm and per-farm subscriptions/quota/BYOK/OAuth grants.
- Source farm -> actor lock order; live authorization after waiting; no provider I/O.
- Feature OFF by default; never run historical rollback SQL that recreates uniqueness on user.
- Dedicated test PostgreSQL 15432/55432, smartcattle_test only; Redis 16379 DB15.

## Review focus

1. Same actor, different authorizing farms cannot exceed the cap or duplicate a command.
2. Revocation, disabled accounts and token rotation during lock waits deny creation.
3. Partial subscription/journal failure cannot leave a farm, membership or quota allocation.
4. Existing data above a lowered cap stays readable; replay does not create another farm.
5. Switching farms cannot reuse a Sync binding, AI credential, usage bucket or MCP grant.

## Task 1 — atomic create path and migration

**Create:** config/properties/FarmCreationProperties.java; domain/farm/dto/FarmCreationDtos.java;
domain/farm/controller/FarmCreationController.java; domain/farm/service/FarmCreationService.java;
domain/farm/repository/FarmCreationRepository.java (under existing Core Java package);
resources/db/migration/V111__multi_farm_ownership.sql.

**Modify:** ErrorCode.java (one additive code); AuthRequestBodySizeLimitFilter.java
(bound `/farms`); application.yaml; dev/prod Compose; `.env.example`.

**Interfaces:** `FarmCreationService.create(UUID authorizingFarm, String idempotencyKey,
FarmCreationDtos.Request request) -> FarmCreationDtos.Created(UUID farmId, UUID membershipId)`.
Repository owns actor lock/live access, ownership count and immutable receipt reads/inserts;
service reuses FarmRepository, FarmMembershipRepository and DefaultSubscriptionRepository.

- [x] Write HTTP/SQL RED tests for creation, same-Owner memberships and 16 KiB body limit.
- [x] Run tests on a dotenv-free source snapshot, confirm behavior failures (not environment errors).
- [x] Implement new path, guarded migration and metadata-only journal/receipt.
- [x] Test normalization, geo policy, unknown fields, worker/admin/unverified/disabled denial,
  feature OFF, cap including suspended/closed farms, key conflict/expiry and rollback failures.
- [x] Check Spring property defaults/invalid values and config forwarding; update contract.

## Task 2 — concurrency and same-owner boundaries

**Create:** MultiFarmCreationConcurrencyIntegrationTest.java and focused multi-farm
isolation fixture/tests under the existing test package. Extend existing MCP grant
regression only where its reusable protocol fixture makes the new case smaller.

- [x] Race duplicate/successive keys through the API, including two source farms and last slot.
- [x] Hold source-farm/actor locks, revoke authority in the owning transaction, assert denial.
- [x] Force enroll/journal failure in the owned schema and assert no partial rows.
- [x] Assert farm A/B listing and edit checks; different subscription/entitlement/AI usage state.
- [x] Assert same installation has distinct membership-bound Sync devices; wrong-farm use denied.
- [x] Assert an MCP grant to A does not authorize B just because the same actor owns B.
- [x] Run related Farm, tenant, Auth-body, Sync, subscription, AI and MCP regression selections;
  report selections/skips separately from a full Core suite.

## Task 3 — handoff and final review

**Create:** docs/api/multi-farm-ownership-handoff.md and corresponding OpenAPI supplement.
**Modify:** docs/api/openapi-core-v1.yaml and API index; configuration/runbook docs as needed.

- [x] Document source-farm header, strict DTO/UUID key, cap error, replay, feature flags and rollout.
- [x] Document FE/mobile cache/cursor/request cancellation and refresh of auth memberships;
  no claim of real FE acceptance or automatic entitlement enforcement when mode is OBSERVE.
- [x] Run relevant Core/contract tests, native Compose validation and package using the isolated runner;
  inspect scope and disclose unavailable Python architecture/AI checks separately.
- [x] Independent review of locking, replay and tenant seams; resolve actionable findings with tests.
- [x] Verify/remove only owned test fixtures/processes. Leave source changes uncommitted for review.

## Execution evidence (18/10/2026)

Runs use a dotenv-free source snapshot in ignored `tmp/multi-farm-verification-*`,
the existing dedicated PostgreSQL container on 15432 (`smartcattle_test`) and
Redis 16379 DB15. Each run generates a temporary database role/password and owned
schemas; its cleanup removes only those role-owned objects. No personal `.env`,
container password or operator key was inspected; no dev/production migration,
provider call, commit, push or activation was performed.

- RED: `tmp/multi-farm-red-05734fbf181d4a579c28.log`: 6 tests, 5 expected behavior
  failures, 0 errors/skips. Missing API/body protection, not an environment failure.
- First GREEN: `tmp/multi-farm-green-a1febf2db6374d458c51.log`: 21 passed, no failures/errors/skips.
- Expanded behavior/concurrency: `tmp/multi-farm-extended-ab21e9b582c44316a687.log`:
  25 passed, no failures/errors/skips. Real PostgreSQL lock waits are observed before
  releasing source/user locks; no timing-only assumption of a race.
- Isolation/contract: `tmp/multi-farm-isolation-1b52fd4d01974241a9d3.log`:
  47 passed, no failures/errors/skips. Includes shared-Owner farm edits, per-membership
  Sync devices, synthetic encrypted BYOK settings, AI usage and separate MCP grants.
  MCP case checks the grant/current-rights service, not a live native AI client.
- First broader regression: `tmp/multi-farm-regression-c3f7cebbf52d458691d3.log`:
  293 discovered, 0 assertion failures, 48 environment/setup errors in the three
  inherited fixed-schema entitlement classes. Existing schemas belonged to another
  role; their data/permissions were not changed. This run failed, not acceptance.
  Those three classes now use the existing per-class `AgentQuotaTestSchema`; the
  two ENFORCE classes reuse the existing guarded readiness configuration for that
  schema prefix. Business assertions/modes are retained; no production guard changes.
- Independent implementation review found no product P1/P2. Fixed the P3 API-doc
  mismatch (`REQUEST_TOO_LARGE`, not `PAYLOAD_TOO_LARGE`) and asserted the code for
  fixed-length/chunked oversized bodies. Follow-up caught a test-only readiness
  schema allowlist mismatch, resolved by reusing the existing dynamic-schema fixture.
- Final exact-source regression/package: `tmp/multi-farm-final-a260fef340b549e98846.log`:
  **293 passed, 0 failures, 0 errors, 0 skips; BUILD SUCCESS**, 5m17s, finished
  18/10/2026 21:20:20 +07. The selection includes all new multi-farm tests plus
  existing auth/onboarding/refresh, farm/worker, capacity/usage, Sync and MCP OAuth/grant
  regressions. Both the Boot JAR and attachment-validator classifier were packaged.
  Counts from earlier overlapping runs are not added to 293. This is a focused
  affected-backend selection, **not** a newly executed full Core/AI suite.
- Follow-up independent review confirmed the 413 contract and readiness fixture fixes;
  no remaining actionable finding in the reviewed feature scope. It did not claim
  live FE/mobile/provider acceptance. Reviewer closed after completion.
- Final cleanup check: all seven exact task-owned PostgreSQL roles removed, no
  remaining synthetic key directories; owned Maven/Compose processes exited.
  Existing fixed test schemas, data, permissions and running user containers retained.

Configuration checks: both installed Compose `config --quiet` validations passed
for dev/prod, with only the public `.env.example` plus synthetic required values
in a cleared child environment. No containers started. The standalone installed
Compose executable was used because clearing inherited environment prevented Docker
CLI plugin discovery. Feature source/config/API documents match the tested snapshot
by SHA256 (27 paths, excluding the spec/plan evidence documents).

Environment limit: global Python and the existing AI venv Python are unavailable on
this host. No environment repair/install was attempted. Java/SnakeYAML contract tests
parse both Compose files and API documents and resolve the feature's local references;
this does not claim the Python architecture/AI suites were run for this feature.

## Handoff status

29 feature paths (27 runtime/config/contract/test paths plus this plan and the spec).
No changes staged/committed/pushed. Original unrelated skill/AGENTS/CLAUDE edits
and documentation remain local and untouched. Feature activation, dev/production
migration and real FE/mobile switching acceptance remain operator/team decisions.
