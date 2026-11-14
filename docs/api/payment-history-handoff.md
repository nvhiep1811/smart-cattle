# Owner payment transaction history

Route: `GET /api/v1/farms/{farmId}/subscription/payments`.
Contract: [OpenAPI](openapi-payment-history-v1.yaml), indexed in the Core OpenAPI and API README.

## Read contract

- Current authenticated Owner only, via existing `FarmBillingAccess.require(farmId)`; this billing read does not invoke business-write entitlement guards and remains available when entitlement is READ_ONLY. Existing ACTIVE/PENDING_ACTIVATION farm-state rules are preserved, not expanded to stopped farms.
- Optional `X-Farm-Id` must equal the path farm. JWT, fresh membership/session checks and existing Redis throttling apply. The read uses stored local evidence and never invokes a payment provider; test fixtures remain isolated from dev/prod services.
- `page=0`, `size=20`, maximum size 50, matching `PageResponse`. Out-of-range pages have empty items but retain the filtered total.
- Optional `from` inclusive / `to` exclusive apply to server timestamps as `Instant`, not provider text. Both present require `from < to`.
- Optional exact `status` and `kind` filters combine with AND before paging/counting. See schema enums; these are event/journal statuses, not order statuses.
- Sort `recordedAt DESC, id DESC`; source identity is namespaced (`payment:<event UUID>`, `refund:<resolution UUID>:2`, `event-refund:<action UUID>`, `credit:<journal UUID>`). `reference` is this safe local identity, never provider/operator evidence.
- Full rows plus page total are returned by one SQL statement. Every join is scoped to the authorized farm. There are no per-order lookups, payment-provider calls, locks or persistence mutations.

## Financial meaning and caveats

| Kind | Evidence | Signed amount and status |
| --- | --- | --- |
| PROVIDER_PAYMENT | Each persisted farm-bound `subscription_payment_events` row | Positive reported amount, original event state. A REJECTED/UNMATCHED event is not a confirmed cash receipt. Additional transfers remain distinct. |
| MANUAL_REFUND | Upgrade resolution step 2 or an event-resolution action with `REFUND_RECORDED` | Negative recorded cash amount, timeline status RECORDED. Approval alone creates no money-out entry. This is an operator's record, not proof that this API executed a bank transfer. |
| CREDIT_CONVERSION / CREDIT_CHARGE / CREDIT_REVERSAL / CREDIT_DELAY / CREDIT_PAID_RESOLUTION | Each immutable `subscription_credit_journal` entry | Exact signed credit delta, timeline status RECORDED. Non-cash, including zero-delta journal entries. |

No cash/credit aggregate is exposed. Do not sum across kinds or treat all positive provider-event amounts as revenue. A credit-only UPGRADE creates credit entries, not a fabricated cash payment. Quotes, held/released reservations, refund requests and refund approvals are not money moved and do not independently create transaction rows.

Provider-event `resolutionState` reports the current resolution metadata, including REFUND_APPROVED vs REFUND_RECORDED, without inventing another transaction. It is null when no resolution exists or on non-provider rows.

Display plan ID/version/code/name and operation use historical order/quote evidence. Missing historical display snapshots stay null; never substitute current catalog names or guess an operation. Reversals inherit their original journal entry's association (the existing ledger rejects reversing a reversal).

Only events with an explicit persisted order binding can be scoped. Unbound/unknown events are omitted, even if an order code resembles a farm's order; reconciliation remains an operator concern. No webhook raw time/body, event hash, provider reference/channel/link/request, rejection/error text, operator evidence reference/reason, key or secret is in the DTO.

Each response's rows/count share one SQL snapshot. Separate offset-page requests are not a frozen export: concurrent inserts can shift later pages, and provider-event states can advance without changing entry identity. There is no cross-request cursor/snapshot guarantee.

The history endpoint itself adds no table. Its integrated query depends on the event-resolution tables in V155, in addition to V22/V23/V26, V72, V135–V139, V142, V149/V150 and V154. Apply the complete migration set before using this version. Existing farm-order, event-bound-order, farm-journal and source primary/unique indexes support the joins. This is not a measured production query-plan/performance claim; profile before adding speculative indexes.

V155 event-resolution records are included explicitly: only `REFUND_RECORDED` creates a refund row; latest resolution state is metadata on its provider-event row. This includes partial-transfer refunds without combining incoming transfers into a fabricated full payment. The API does not create refund/credit policy or expand credit to PURCHASE/RENEW.

## Verification and FE handoff

Owned files (relative to this isolated worktree):

- `services/core-service/src/main/java/com/smartcattle/core_service/domain/subscription/dto/PaymentHistoryDto.java`
- `services/core-service/src/main/java/com/smartcattle/core_service/domain/subscription/repository/PaymentHistoryRepository.java`
- `services/core-service/src/main/java/com/smartcattle/core_service/domain/subscription/service/PaymentHistoryService.java`
- `services/core-service/src/main/java/com/smartcattle/core_service/domain/subscription/controller/PaymentHistoryController.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/integration/subscription/PaymentHistoryIntegrationTest.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/contract/PaymentHistoryOpenApiContractTest.java`
- `docs/api/openapi-payment-history-v1.yaml`, `docs/api/payment-history-handoff.md`
- Small link/reference additions only: `docs/api/README.md`, `docs/api/openapi-core-v1.yaml`

Only main runs Maven/DB to avoid concurrent shared `target` writes. Use the guarded isolated `smartcattle_test` fixture on loopback **15432** and test Redis **16379**, with the existing injected test credentials/configuration; never source `.env` or point at development services.

From `services/core-service`, main should run:

```text
mvn -Dtest=PaymentHistoryIntegrationTest test
mvn -Dtest=PaymentHistoryIntegrationTest,PaymentHistoryOpenApiContractTest test
```

Add the repository's existing module-boundary/API-coverage checks to the integrated acceptance run. No Maven process was launched by the history worker.

Integration class: `com.smartcattle.core_service.integration.subscription.PaymentHistoryIntegrationTest`.

1. `authorizationRejectsAnonymousForeignOwnerWorkerAndRevokedMembership`
2. `rejectsMismatchedSelectorAndFarmScopedSessionRevocation`
3. `ownerReadsEmptyHistoryWithoutAnActiveSubscriptionOrBusinessWriteEntitlement`
4. `keepsEveryProviderEventDistinctAndUsesOnlyOrderSnapshotsAndSafeLocalReferences`
5. `excludesUnboundAndForeignEventsEvenWithMatchingProviderCodesOrAnOwnedSecondFarm`
6. `pagesDeterministicallyAcrossTiedServerTimesAndFiltersBeforeCounting`
7. `rejectsInvalidPagingDatesAndUnknownFilters`
8. `creditOnlyUpgradeProducesJournalMovementsNotFabricatedCashAndReadsHaveNoSideEffects`
9. `refundApprovalIsNotMoneyMovedButRecordedRefundIsDistinctFromItsPayment`
10. `resolvedPaymentCreditIsSeparateNonCashEvidenceNotAnotherReceipt`
11. `zeroCreditWithoutOrderDoesNotInventAnOrderOrReadCurrentCatalogNames`
12. `instantBoundsPreserveSubMicrosecondExclusivityAndOffsets`

Contract class: `com.smartcattle.core_service.contract.PaymentHistoryOpenApiContractTest`:

1. `historyIsIndexedAuthenticatedReadOnlyAndDocumentsAllFilters`
2. `historySchemaMatchesNarrowDtoWithoutProviderOrInternalPayloads`

Tests were written before production, use real HTTP/JWT/SQL with the existing `AgentQuotaTestSchema` dedicated-database guard, and synthetic financial evidence only. The initial RED run had 12 assertion failures for the missing route and zero errors. Final integrated acceptance on 2026-11-14 passed: 4,634 Core tests, zero failures/errors, 20 conditional skips; packaging passed, and the packaged attachment-validator test subsequently passed separately. The remaining 19 conditional skips are not acceptance evidence for live providers, production restore, workload or FE integration. Detailed local evidence is retained in `tmp/audit-full-core-acceptance.log` and is intentionally not part of the contract deliverable.

For FE integration, apply the complete migrations through V157 and rebuild the matching Core version. Read the paginated history route directly; no per-order fan-out is needed. Keep open orders on the existing orders endpoint. Use the kind/status enums in the OpenAPI rather than guessing financial success from a positive amount. This release does not issue invoices. FE end-to-end acceptance and production query performance remain separate checks.

GitNexus limitation: the registered `smart-cattle` index points at canonical commit `6a65fdd`, not this worktree's `f21714d`. Query/context/impact were requested; `FarmBillingAccess` was not found and impact returned UNKNOWN, not a safety proof. No existing Java production symbols are edited. Source callers used as patterns: `SubscriptionReadService.active` and `SubscriptionOrderService.list` call FarmBillingAccess; the new dedicated service/controller do not alter settlement, lock order, audit, idempotency or Sync paths. Canonical index was not rebuilt or modified.
