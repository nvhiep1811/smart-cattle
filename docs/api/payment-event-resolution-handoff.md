# Bounded payment event resolution

Scope: F01/F02/L01/L06, `feature/payment-history`, base `f21714d`. No provider refund/charge call, credit purchase/renewal, cashout, balance deletion or farm-to-farm transfer.

Standalone contract: `openapi-payment-event-resolution-v1.yaml`, referenced from the Core OpenAPI index and API README.

## Operator command

`POST /api/v1/admin/payments/event-resolutions/{farmId}/{orderId}/{eventId}`

Application JWT, current SUPER_ADMIN and `Idempotency-Key` required. The service locks farm → order → event/settlement and revalidates the current application session/account after those locks. Request fields:

- `action`: `APPLY`, `APPROVE_REFUND`, `RECORD_REFUND`.
- `expectedVersion`: 0 initially, 1 after approval.
- `reconciledAndUndisputed`: true; explicit operator attestation, not an automatic provider verification.
- `transferVerified`: true for RECORD_REFUND, after the operator verifies a completed external refund.
- `evidenceReference`: 3–120 ASCII letters/digits or `._:-`; review evidence for APPLY/approval, actual outbound transfer reference for recording.
- `reason`: nonblank, at most 500 characters.

`GET /api/v1/admin/payments/event-resolutions?limit=25&offset=0` is the bounded current-operator queue (limit 1–100, offset 0–10000). It includes valid partial-transfer evidence otherwise marked REJECTED by the exact-amount settlement contract, pending ordinary reconciliation and approved refunds. Completed actions disappear; original event rows remain intact.

All three identity path parameters are bound together; an event cannot be substituted from another farm/order. Exact replay returns the original immutable receipt after current authority is rechecked. Changed payload/key reuse, stale version or changed original source snapshot conflicts. Receipt fields: id, farmId, orderId, eventId, version, state, amountVnd, recordedAt. Provider reference/amount/history are not rewritten.

APPLY uses the existing purchased-offer/policy/basis validation and entitlement/receipt transaction. Only a verified ordinary primary payment can apply. An invalid/stale basis rolls back the operator action and re-open; it does not weaken normal entitlement guards. Legacy operator recovery retry may reopen an ordinary parked settlement only with matching successful evidence, active/pending farm and no resolution choice/refund action.

APPROVE_REFUND never moves money or closes a payment as refunded. It fences primary settlement/reconciliation leases and keeps the obligation open. RECORD_REFUND records the operator's verified external transfer. The same normalized outbound reference cannot cover two payment events, including across the existing upgrade refund flow.

Additional funds and successful-but-amount-mismatched individual transfers can only use manual refund; they cannot be allocated to the original entitlement or converted into credit. A primary UPGRADE payment still uses its existing owner-choice resolution. Refunding an extra event does not change/fence the original payment's entitlement application, receipt or settlement. An ordinary order closes as PAYMENT_RESOLVED only when no entitlement was applied and all known successful events have recorded refunds, plus either its primary refund is recorded or an authenticated PAID observation exactly reconciles the sum of those real individually evidenced transfers. Partial refunds without that evidence do not imply a cancelled/fully-paid checkout. Money arriving after financial closure is retained for operator reconciliation and cannot create a new automatic settlement for the closed order.

## Ambiguous provider aggregate

A signed PAID link without one exact individual transfer reference is retained as `provider_observation` and parked `OPERATOR_NEEDED`. It never becomes a synthetic full-amount bank event and never grants an aggregate entitlement. When the authenticated lookup contains individual transactions, the provider adapter preserves their actual amounts, references and optional provider times as typed transfer facts. Recovery validates the stored merchant/order/link and current lease before passing each fact through the existing event identity/deduplication boundary in the same transaction. A prior webhook remains the original event, including its hash; the lookup cannot rebind that reference to the aggregate amount.

### Missing-webhook recovery

1. Recovery may obtain individual evidence either from the existing signed webhook or from the signed, authenticated provider GET response. Tampered or inadmissible transaction data cannot create incoming facts. A link total alone still cannot create them.
2. For a parked order, use `GET /api/v1/admin/payments/recovery?kind=RECONCILIATION` and the existing versioned operator retry if a fresh lookup is needed. Repeated lookups do not duplicate bank references. Do not rebind historical orders to a new merchant or invent a signature/body to make reconciliation pass.
3. A 4,000 + 6,000 VND split payment on a 10,000 VND order stays two individual events. The exact-order settlement contract does not combine them into an entitlement; they remain visible for operator review/manual refund. A single exact fully paid transfer keeps the existing automatic settlement flow.
4. Once those real events exist, `GET /api/v1/admin/payments/event-resolutions` exposes their eventIds. Use their exact recorded amounts for separate manual refund approvals/records; never reuse an incoming payment reference as outbound refund evidence. The API records a completed external refund, not an actual bank transfer.

If the provider supplies no recoverable individual transaction evidence, keep the order parked and escalate merchant/provider evidence retrieval. A manually completed refund does not authorize inventing a missing incoming event. No provider-side redelivery API, arbitrary operator transfer-import API or automatic combined split-payment allocation is introduced. Production merchant behavior and live provider acceptance remain unverified by the synthetic loopback tests.

For a single exact transfer, recovery retains the signed transaction's original time only when its
amount/reference match that individual fact. It never uses the link total, lookup time or server clock
as payment time. UPGRADE still requires the existing deadline/dispatch/basis proof. Missing or invalid
time remains TIME_UNPROVEN; a matching duplicate may append trusted supplemental proof through the
existing guard without rewriting the original webhook/hash or bypassing an Owner resolution choice.

The typed transaction list is deliberately **in-memory provider evidence**, ignored by JSON serialization
and deserialization in both boundary records. Persisted observation JSON retains the legacy seven-field
shape for strict older readers; individual transfer events/proofs are stored in their existing journals.
Reloading an observation from the database does not recreate authenticated transaction facts or authorize
settlement. A fresh trusted lookup/webhook is required for that boundary.

## History integration (owned by the history implementer)

Migration V155 adds:

- `subscription_payment_event_resolution_actions`: append-only decision journal. Join on payment_event_id and farm_id/order_id. Unique event/version; versions 1 (APPLIED or REFUND_APPROVED), 2 (REFUND_RECORDED). `amount_vnd` is bound to the original event by composite FK. Display the latest action state independently from the unchanged incoming event state. Final cash refund amount is the version-2 amount only; do not double-count approval or the original applied event.
- `subscription_payment_refund_evidence`: immutable global, case-normalized outbound reference registry, unique payment_event_id. Covers EVENT and existing UPGRADE refund sources through DB triggers; no duplicate allocations across those workflows. Do not expose evidence/reference/reason/actor IDs to owner history unless explicitly included in its allowlist.

An extra-event refund does not alter the primary settlement. History should therefore query actions per event, not infer refund totals solely from settlement state. Ordinary refunded primary settlement becomes RESOLVED_WITHOUT_APPLICATION; the order may remain open while an extra event is unresolved. Existing upgrade resolution/credit journals remain unchanged.

## Farm credit policy (L06)

New FARM_CREDIT choices and new CREDITED confirmations require ACTIVE farm, currently valid purchased monetary coverage and an active valid higher schema-2 offer under the existing UpgradePolicyComparison. Catalog locks and a post-lock expiry check protect the decision. Otherwise choose MANUAL_REFUND. An old requested credit choice may be explicitly amended to manual refund while still REQUESTED; its prior receipts replay unchanged. Existing credited balances remain intact, including when later expiry/catalog changes make upgrades unavailable. There is no automatic cashout or retrospective conversion of CREDITED records.

## Migration preflight and rollback

Apply V155–V157 as one tested release before starting this binary; the history query also uses V155.
Before V155 on a nonempty database, an authorized operator must check historical upgrade refund evidence:

```sql
SELECT lower(evidence_reference) AS normalized_reference, count(*) AS recorded_refunds
FROM subscription_payment_resolution_actions
WHERE step = 2
GROUP BY lower(evidence_reference)
HAVING count(*) > 1;
```

This query is read-only but its references are sensitive operational evidence: do not paste results into
public reports or Owner-facing responses. If it returns rows, stop the rollout and reconcile the original
refunds with the operator. Do not delete journal rows, rewrite evidence or weaken uniqueness to force the
migration through. V155 deliberately fails closed when the new cross-workflow registry cannot represent
historical evidence uniquely; PostgreSQL transactional migration prevents a partially installed registry.
This is a deployment preflight, not a claim that production data was inspected here.

For application rollback, stop the new commands and workers, retain the expanded schema and all journal
evidence, and restore a verified compatible binary/configuration. Do not run destructive down-migrations
on financial history. Orders already resolved without entitlement must not be reopened automatically.
The 23 removed Gemini files were test-only, not a runtime fallback. Vision rollback separately requires
the complete approved model/metadata/release-manifest set; see the classifier release handoff.

## Runner handoff

Only the main runner executes Maven or DB tests. Requested focused suite:

```powershell
./mvnw.cmd '-Dtest=PayOsLookupTest,PaymentRecoveryIntegrationTest,PaymentEventResolutionIntegrationTest,PaidUpgradeResolutionIntegrationTest' test
```

Run from services/core-service with the existing dedicated-test configuration (never production data). Include PaymentBoundaryArchitectureTest, PaymentSettlementIntegrationTest and PaymentChannelRoutingIntegrationTest in regression. F01 transport patch is owned by main; the financial implementer owns only its new transport regression tests and coordinator park handling.

Verification status must be taken from the main runner's actual reports; source/diff checks are not DB/concurrency acceptance.

### Owned file manifest

Production additions under `services/core-service/src/main/java/com/smartcattle/core_service/`:

- `domain/platform/payment/PaymentEventResolutionOperatorController.java`
- `domain/subscription/resolution/PaymentEventResolutionDtos.java`
- `domain/subscription/resolution/PaymentEventResolutionRepository.java`
- `domain/subscription/resolution/PaymentEventResolutionService.java`
- `domain/subscription/upgrade/CreditResolutionEligibility.java`
- `domain/subscription/upgrade/CreditResolutionRepository.java`

Modified production files under the same root:

- `domain/platform/payment/PaymentRecoveryOperatorService.java`
- `domain/subscription/repository/PaymentSettlementRepository.java`
- `domain/subscription/service/PaymentRecoveryCoordinator.java`
- `domain/subscription/service/PaymentRecoveryService.java`
- `domain/subscription/upgrade/PaidUpgradeResolutionRepository.java`
- `domain/subscription/upgrade/PaidUpgradeResolutionService.java`

Tests under `services/core-service/src/test/java/com/smartcattle/core_service/`:

- `integration/payment/PayOsLookupTest.java` (tests only; main owns transport implementation)
- `integration/subscription/PaymentRecoveryIntegrationTest.java`
- `integration/subscription/PaymentEventResolutionIntegrationTest.java` (new; includes parent-owned history regression)
- `domain/subscription/upgrade/PaidUpgradeResolutionIntegrationTest.java`

DDL: `services/core-service/src/main/resources/db/migration/V155__payment_event_operator_resolution.sql`. Docs: this handoff and `docs/api/openapi-payment-event-resolution-v1.yaml`. No V156/V157, PaymentHistory files, receipt/lifecycle publishers, ledger consume/reverse or unrelated changes were edited by this implementer.

Latest focused rerun targets after the first GREEN attempt: per-fixture-IP event tests, domain CONFLICT for a cross-workflow reused refund reference, and `PaymentRecoveryIntegrationTest#operatorRequeueRevalidatesTokenEpochAfterWaitingForFarmLock`. The parent owns execution/results and the history SQL integration.
