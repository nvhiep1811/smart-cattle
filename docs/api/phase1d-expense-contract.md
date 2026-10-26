# Phase 1D.3 — Expense API contract

Status: expense slice implemented; FCR is implemented separately and documented in phase1d-fcr-contract.md. Independent final review remains pending. This document does not certify full Phase 1D completion.

All routes below use `/api/v1`, bearer authentication, and `X-Farm-Id`. Writes require `Idempotency-Key`. Responses use `ApiResponse<T>`. Command receipts retain the original response without a TTL; a replay does not repeat side effects.

| Method | Route | Access / behavior |
| --- | --- | --- |
| POST | `/expense-records` | Owner creates manual costs; worker requires a currently assigned task and matching scope. Returns 201. |
| GET | `/expense-records` | Paginated; worker sees only own or currently assigned records. |
| GET | `/expense-records/{id}` | Same row-level visibility as the list. |
| PATCH | `/expense-records/{id}` | Owner only, active manual expense only; correction reason required. |
| POST | `/expense-records/{id}/void` | Owner only, active manual expense only; reason required. Returns 200. |
| GET | `/expense-records/total?from=YYYY-MM-DD&to=YYYY-MM-DD` | Owner only; ACTIVE expenses in `[from,to)`, maximum 366 days. |

## Manual records

Required creation fields: `category`, nonnegative `amount`, `incurredDate`, and `description`. At most one of `barnId`, `cattleId`, or `productionBatchId` may be supplied; none means a general farm expense. Optional references are `feedTypeId`, `medicationId`, and `workTaskId`. All references must belong to the selected farm. SOLD/EXITED cattle remain valid financial targets; deleted profiles do not.

Clients cannot provide `sourceType`/`sourceId`. PATCH permits category, amount, incurred date and description with a required reason; scope and source references cannot be reassigned. VOID retains historical amounts rather than deleting the expense. SUPER_ADMIN does not bypass tenant authorization.

## Automatic source expenses

INTAKE, FEED and TREATMENT use frozen amounts from their source records. Source identity is unique within a farm. Repeating a source hook does not create another expense or use a newer catalog price. Source expenses cannot be independently patched or voided through the manual expense API. Voiding a feed log voids its expense within the same transaction. Treatment records currently have no correction/void endpoint.

Deleting an unused mistaken cattle profile voids its automatic INTAKE expense within the cattle command transaction, with an actor, timestamp, reason and audit entry. The original amount is retained but excluded from totals. Failure to write the expense audit rolls back the whole deletion; replay does not duplicate the void audit. Any non-INTAKE expense history linked to the cattle blocks mistaken-profile deletion and batch reassignment, including voided history. This is not a sale/exit procedure and does not reverse costs for SOLD/EXITED cattle.

V7 backfills nondeleted intake and historical feed/treatment snapshots, preserving feed void state and source uniqueness. V7 remains immutable after application. Financial totals sum expense records only, never expense plus the original intake/feed/treatment amounts.

The OpenAPI companion is `openapi-finance-v1.json`, linked from the core contract and referencing `openapi-fcr-v1.json`. Final Phase 1D review remains pending.
