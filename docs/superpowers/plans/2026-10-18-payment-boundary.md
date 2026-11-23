# Payment Boundary Implementation Plan

> **For agentic workers:** Use Superpowers executing-plans (Native), then one
> independent reviewer. No automatic commits, pushes, merges or worktrees.

**Goal:** Remove payOS transport DTO dependencies from subscription orchestration
while retaining existing checkout, reconciliation, webhook and stored-data behavior.

**Architecture:** Domain-owned payment records and a channel-keyed gateway port;
one real payOS adapter wraps the existing create/query client. Preserve the durable
intent/observation/event/settlement transaction boundaries and provider-specific ingress.

**Tech Stack:** Existing Spring Boot 4.1.1, Java 21, JPA/JDBC, PostgreSQL, Redis,
Jackson 2/3. No new dependency or migration.

**Spec:** [Approved payment boundary design](../specs/2026-10-18-payment-boundary-design.md).

## Global constraints

- Preserve 29 existing multi-farm paths and unrelated local files. Stay in the current
  checkout until a separate commit/branch operation is explicitly authorized.
- No private `.env`, operator keys, container secrets, real provider I/O or dev/production data.
- Keep API/JSON shapes, PAYOS variables, VND, numeric merchant order code, constraints
  and `/webhooks/payos`; no stub methods, VNPay/MoMo beans, currency/refund support or fallback.
- Keep one configured merchant channel. Registry uses exact channel IDs, never prefix matching.
- No provider call inside a caller transaction or while holding domain locks.
- Use top-level Java imports. Run GitNexus impact before existing symbol edits; treat
  degraded/malformed graph results as a limitation, not proof of zero impact.
- Test on a dotenv-free snapshot and a fresh role/schema in loopback smartcattle_test
  on 15432/55432, Redis 16379 DB15; keep previous fixed schemas/data unchanged.
- User already prefers Native execution; plan review is required before product edits.

## Review focus

1. Old CREATING/PENDING/RECONCILIATION_REQUIRED JSON must deserialize identically;
   a naming-only DTO extraction must not strand outstanding payments (Task 1/2).
2. Operator changes channel while an old intent remains: do not query a new merchant
   or resend create; unknown old channel is unavailable with durable evidence (Task 2).
3. PAYOS disabled or registry duplicate: disabled returns the established 503 without
   provider I/O; duplicate configuration fails startup (Task 1/2).
4. Recovery and webhook for the same payment arrive in either order: same-reference
   replay cannot double-apply entitlements or duplicate receipt publication (Task 2).
5. Webhook unsigned success/code spoof, wrong amount/link/currency, or transaction
   authority revoked during wait: retain existing rejection/authorization behavior (Task 2).

## Task 1 — records, adapter and registry with compatibility tests

All Java paths below are relative to
`services/core-service/src/main/java/com/smartcattle/core_service/`.

**Create:**

- `domain/subscription/dto/PaymentProviderDtos.java`: domain records `CreateLink`,
  `PaymentLink`, `Observation`, `VerifiedPaymentEvent`.
- `domain/subscription/gateway/PaymentGateway.java`: create/query/recovery normalization port.
- `domain/subscription/gateway/PaymentGatewayRegistry.java`: immutable exact channel map.
- `integration/payment/PayOsPaymentGateway.java`: adapter to the two existing clients.
- `integration/payment/PayOsPaymentEvidence.java`: provider evidence normalization only.
- Tests: `integration/payment/PayOsPaymentGatewayTest.java`,
  `domain/subscription/gateway/PaymentGatewayRegistryTest.java`,
  `PaymentProviderCompatibilityTest.java` (under the corresponding test package root).

**Interfaces:**

- `CreateLink(long orderCode, long amount, String description, URI cancelUrl,
  URI returnUrl, Instant expiresAt)`; `PaymentLink(long orderCode, long amount,
  String paymentLinkId, URI checkoutUrl, String qrCode)`.
- `Observation(long orderCode, long amount, String paymentLinkId, String status,
  long amountPaid, long amountRemaining, String reference)`. Preserve null-reference
  semantics and the six-argument convenience constructor used by current tests.
- `VerifiedPaymentEvent(long orderCode, long amount, String currency, String paymentLinkId,
  String reference, String providerCode, boolean success, String transactionDateTime,
  String eventHash)`. It is internal evidence, not an inbound HTTP body or client claim.
- `PaymentGateway.channel(): String`, `create(CreateLink): PaymentLink`,
  `lookup(long orderCode, long expectedAmount): Observation`,
  `recoveredEvidence(Observation): VerifiedPaymentEvent`.
- `PaymentGatewayRegistry(Collection<PaymentGateway>, String checkoutChannel)`;
  `checkout(): PaymentGateway`, `require(String channel): PaymentGateway`.
  Reject blank/invalid/duplicate registered IDs; require unknown/unregistered =>
  AppException SERVICE_UNAVAILABLE. Empty registry is valid when disabled.
- `PayOsPaymentGateway(String channel, PayOsClient, PayOsQueryClient)` maps fields
  without changing identity/precision/nullable state; no transport reimplementation.
- `PayOsPaymentEvidence.webhook(PayOsWebhook): VerifiedPaymentEvent` retains raw
  providerCode and derives success from signed code `00` (never trusts an outer flag).
  `recovered(Observation): VerifiedPaymentEvent` requires complete PAID, positive
  matching safe integers, nonblank link/reference, zero remaining, preserving the
  existing synthetic `00/true` and recovered hash formula byte-for-byte.

- [x] Add characterization tests for old non-null request/link/observation JSON,
  Instant/URI/long values, missing/null reference, and same JSON serialized by new records.
- [x] Add tests for adapter mappings and unknown/duplicate/disabled/exact-match registry.
  Registry tests demonstrate channel IDs are not provider-prefix routing.
- [x] Confirm the new behavior/architecture tests fail before implementation; separate
  missing-type compile RED from an actual behavior RED where feasible.
- [x] Implement the small DTO/port/registry/adapter/evidence units; run the same tests GREEN.
  Do not wire them into production until Task 2 tests pin the existing boundary behavior.

## Task 2 — wire existing dispatch/reconciliation/settlement without changing public contracts

**Modify:** `domain/subscription/dto/PaymentDispatchDtos.java` and these service files:
`PaymentCheckoutService`, `PaymentDispatchCoordinator`, `PaymentReconciliationCoordinator`,
`PaymentDispatchService`, `PaymentSettlementService`, `PayOsWebhookService`;
repositories `PaymentDispatchRepository`, `PaymentSettlementRepository`;
`integration/payment/PayOsConfiguration.java`.

**Interfaces and ownership:**

- `Ticket` retains the same fields and JSON shape, but request/link/observation types
  become `PaymentProviderDtos` records. Repositories decode old JSON into those types.
- `PaymentDispatchCoordinator` depends on registry, ledger and configured callback URIs.
  Default registry selection supplies the configured channel to `ledger.begin`; only
  send=true calls create. Keep the no-caller-transaction guard and uncertain behavior.
- `PaymentReconciliationCoordinator` obtains the stored Ticket through the existing
  live-authorized, throttled ledger path, then `registry.require(ticket.channel())`.
  Resolve outside the provider-exception catch: an unknown channel must return 503,
  not become an apparently successful unknown observation. Lookup failure retains
  current unknown-observation behavior; never invokes create. Fully paid evidence is
  normalized by the selected adapter and passed to `settlements.accept(channel,event)`.
- `PaymentDispatchService` retains lock ordering, complete/uncertain/observation validation,
  policy/price checks and token fence. Only types change; VND remains an explicit scope.
- `PaymentSettlementService.accept(String, VerifiedPaymentEvent)` retains binding,
  amount/currency/link/ref checks and replay conflict logic; success is normalized by
  the adapter, not `providerCode == 00` in generic domain code. Remove the payOS-specific
  `acceptRecovery` entry point; coordinator/provider adapter own recovery normalization.
- `PayOsWebhookService` remains the existing provider-specific ingress facade: verifier
  first, then PayOsPaymentEvidence.webhook, then settlement. No provider routing by
  unverified payload and no public generic evidence endpoint.
- Existing `PayOsConfiguration` registers one adapter only when enabled and a registry
  wired with the existing PAYOS_CHANNEL; disabled registry is empty. Existing property
  validation/credentials/callback HTTPS restrictions and client close lifecycle stay intact.
- Do not keep legacy overloaded constructors/methods importing payOS solely to save test
  edits. Update internal tests to the domain boundary and use the adapter where testing
  a payOS integration. Public HTTP clients do not require any change.

**Tests requiring compile-level updates:** `PaymentDispatchIntegrationTest`,
`PaymentSettlementIntegrationTest`, `PaymentDispatchDtoContractTest`,
`EntitlementTimelineIntegrationTest`, `LegacyEntitlementCoverageIntegrationTest`,
`SubscriptionCancellationIntegrationTest`, and any additional references found by
`rg` for affected constructor/acceptRecovery/ledger payload signatures. Preserve assertions;
synthetic setup events use a clearly named fixture mapper, not a new product bypass.

**New tests:** `PaymentBoundaryArchitectureTest`, `PaymentChannelRoutingIntegrationTest`.

- [x] Run dispatch/settlement/JSON characterization before rewiring on a fresh isolated schema;
  run the unchanged order/webhook suites in the broader post-wiring regression gate.
  If a fixed-schema test is blocked, reuse AgentQuotaTestSchema and guarded readiness
  rather than altering permissions or test expectations.
- [x] Write a regression RED showing reconcile after channel change calls the wrong
  client today; assert the new path returns 503 with no create/lookup and unchanged intent.
- [x] Rewire domain DTOs, adapters/registry and provider normalization; update tests to
  compile against the new internal signatures without changing public response assertions.
- [x] Test dispatch replay/race/timeout, result persistence failure, revoked Owner and
  channel mismatch; inspect that no DB lock spans provider I/O.
- [x] Test unknown/duplicate/disabled config, invalid signature/spoofed success and
  incomplete PAID evidence; add recovery/webhook order permutations and original hash checks.
- [x] Dependency test bans `integration.payment` field/parameter/return types in core orchestration,
  repositories and shared DTOs, explicitly exempting only the payOS ingress facade.
- [x] Run all changed/referencing tests plus order, entitlement, cancellation, receipt email,
  platform revenue and webhook security regressions; require 0 unaccounted failures/errors.

## Task 3 — handoff, package and independent review

**Create:** `docs/api/payment-boundary-handoff.md`.
**Modify:** `docs/api/README.md` with a link and operating limits. No OpenAPI operation
changes unless verification discovers a discrepancy requiring explicit correction.

- [x] Document preserved API/schema/JSON, payOS-only scope, no client provider selection,
  no failover after uncertain dispatch, channel rollover restriction and operator recovery.
- [x] Document future-provider requirements: merchant/channel binding, verified ingress,
  amount/currency precision, event identity, schema needs and sandbox acceptance; no promise
  that a new provider only needs URL/key changes.
- [x] Build/package from the exact tested dotenv-free source snapshot; run related regression
  selection including MultiFarm tests to protect the pending feature. Report focused vs full
  suites and opt-in skips separately. No use of previous passing counts as current evidence.
- [x] One fresh read-only reviewer checks the final feature diff, spec alignment, evidence,
  lock/order/replay/trust invariants and rollback compatibility. Fix actionable findings with tests.
- [x] Close the reviewer and owned processes; verify temporary DB roles/schema/key cleanup.
  Keep logs/package evidence in ignored tmp. Do not remove unrelated files or test volumes.
- [x] Leave all product/config/docs changes unstaged, with separate path lists for the already
  completed multi-farm feature and payment refactor. Await user authority for Git handoff.

## Rollback and dependency notes

No database migration or dependency install. New code must read old provider JSON and old
code must read newly written JSON; golden tests exercise both mapper directions. Rollback
uses the previous binary/config without erasing orders/events/settlements. Unknown/unconfigured
merchant channel remains an operator gate; do not fall back to another merchant automatically.

Task 1 defines types used by Task 2; Task 3 verifies the complete path. Existing multi-farm
modifications are preserved, not a dependency of the payment contract. A separate payment
branch is deferred until approved scoped commits allow a clean split; no history rewrite.

## Execution status

Native execution approved on 18/10/2026. All three tasks are complete for the approved
payOS-only boundary. Final regression and package: **408 tests across 44 suites, 0
failures/errors/skips; BUILD SUCCESS**, in 7m48s. This is the related Core selection,
not the entire Core/AI/gateway suite or a real payment/FE/mobile acceptance run.
The fresh independent read-only reviewer found no actionable Critical/Important/Minor
issues. No source changes were required after that review. No commit/push was performed.

### Evidence recorded so far (ignored `tmp/`)

- `payment-boundary-routing-red-b246896a5f2d4299a473.log`: 68 tests; exactly one expected
  runtime RED for wrong-merchant reconciliation; existing dispatch/settlement/DTO pass.
- `payment-boundary-boundary-red-e2a72add841840ac88e3.log`: expected assertion RED for
  provider transport types in Ticket.
- `payment-boundary-transaction-red-a1d1252964784ea9b58a.log`: 19 tests; exactly one
  expected runtime RED because reconciliation did not reject a caller transaction.
- `payment-boundary-gateway-green-52f70186c28f43a4b37a.log`: 6 tests pass.
- `payment-boundary-wiring-green-6fc02e4bd51e4eecbbe3.log`: 80 tests pass.
- `payment-boundary-regression-package-7461b4875daf46089064.log`: 408 tests pass and
  the same snapshot builds/packages successfully. Includes HTTP/signature, dispatch,
  settlement, both webhook/recovery orderings and exactly one receipt, stored-channel
  routing, disabled HTTP endpoints, order/cancellation, entitlement/legacy, platform
  revenue, subscription email and all multi-farm feature tests.

All 1413 git-visible Core files matched the tested snapshot byte-for-byte before the
final run. Public OpenAPI/JSON contracts match the accepted pre-payment snapshot.
The generated test roles and remaining owned objects were removed by the runner;
the final read-only audit found 0 generated roles/root schemas and no test JVM remaining.
No previous test schema, test volume or dev/production data was reset. No key files
were needed. The independent reviewer was closed.

Source manifests (ignored `tmp/`, no staging): `multi-farm-paths.txt` has 29 paths;
`payment-boundary-paths.txt` has 32 paths. `docs/api/README.md` is shared by the two
features and needs hunk-level separation if later committed independently. Unrelated
AGENTS/CLAUDE/skill and documentation changes remain untouched.

Existing compiler deprecation/unchecked warnings and PDF shaded-resource overlap warnings
remain visible; no dependency/build-plugin change is part of this boundary refactor.

Ruling: add the reconciliation no-caller-transaction guard to enforce the same approved
provider-I/O invariant as dispatch, demonstrated RED before wiring. Use a new dotenv-free
payment snapshot, disposable PostgreSQL role/schema and PowerShell runner; preserve the
accepted multi-farm snapshot. Git Bash and host Python are unavailable; no runtime install
or GitNexus/FTS repair is included. Graph impact output was degraded/malformed and was
not treated as evidence of low impact. Runtime regression remains the primary check.

Baseline scope clarification: the pre-wiring run covered dispatch18, settlement48, DTO1
and the expected routing RED, not the HTTP webhook/order suites. Those unchanged public
boundaries are included in the broader post-wiring gate; no pre-wiring HTTP run is claimed.
