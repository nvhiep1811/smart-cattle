# Phase1D.1 feeding and care operations

Vaccination verification is an additive separate domain: see [handoff](core-vaccination-verification-handoff.md) and [OpenAPI](openapi-vaccination-verification-v1.yaml).
Clinical actual completion is not VERIFIED; Sync clinical payload adds only optional executionSessionId, never samples/evidence/GPS/review outcome.

Implemented source contract; this is not a public deployment assertion. Base URL `/api/v1` (servlet context path). No expense or FCR endpoints are implemented in this slice.

## Common contract

- Bearer authentication and `X-Farm-Id: <farm UUID>` are required. ACTIVE farm membership is checked, including for SUPER_ADMIN; there is no platform-role bypass.
- Every write requires `Idempotency-Key` (1–128 nonblank characters), including PATCH and void. Same actor/farm/method/entity-specific route/key and equivalent decoded DTO replays the original response; a different payload returns 409. Current authorization is checked before replay.
- Commands reuse the unchanged `CattleCommandGuard`: farm lock, business rows, audit and receipt share one transaction. Actor comes from authenticated membership, never the body.
- Responses use `ApiResponse<T>`. Lists use `data.items` and `data.page` (`page`, `size`, `totalElements`, `totalPages`). Defaults: page 0, size 20; valid page >=0, size 1–50. Lists are ordered by creation time then ID.
- Bad scope/date/value: 400. No selected-farm authority: 403. Foreign/missing resource: 404. Inactive references, duplicate names/results or terminal/history conflict: 409.
- Business dates/times have no offset: `LocalDate`, `LocalTime`, `LocalDateTime`. Operations use `operations.business-zone`, default `Asia/Ho_Chi_Minh` (environment variable `OPERATIONS_BUSINESS_ZONE`), not the JVM default timezone. Audit timestamps are UTC `Instant`.

## Routes and roles

| Resource | Routes | Write authority |
|---|---|---|
| Feed types | POST/GET `/feed-types`; GET/PATCH `/feed-types/{id}` | Owner |
| Feeding schedules | POST/GET `/feeding-schedules`; GET/PATCH `/feeding-schedules/{id}` | Owner |
| Feed actuals | POST/GET `/daily-feed-logs`; GET `/daily-feed-logs/{id}` | Owner/member; scheduled worker must be assigned |
| Void feed actual | POST `/daily-feed-logs/{id}/void` | Owner, reason required; returns 200 |
| Care schedules | POST/GET `/care-schedules`; GET/PATCH `/care-schedules/{id}` | Owner |
| Care actuals | POST/GET `/care-records`; GET `/care-records/{id}` | Owner/member; scheduled worker must be assigned |
| Work tasks | GET `/work-tasks`; GET `/work-tasks/{id}` | Owner all; worker own assigned tasks. See [UC27/28 lifecycle](uc27-28-work-lifecycle.md) for standalone writes. |
| Materialize work window | POST `/work-tasks/materialize` | Owner/member; worker only own assigned schedules |

POST creates return 201. PATCH, reads, void and materialize return 200. Owners read all selected-farm schedules; workers read only schedules assigned to their verified membership (filtering applies before pagination and total count). Unassigned/another worker's schedule detail returns 404. Catalog and actual-record reads remain farm-member-readable. Work-task detail hides another worker's task with 404. Source-derived tasks continue to follow their source schedule and actual-record APIs; no schedule deletion or actual edit endpoints are added here.

## Feed types and immutable snapshots

POST `/feed-types`:

```json
{"name":"Hay","unit":"bag","kgPerUnit":10,"referencePrice":25,"status":"ACTIVE"}
```

Name is trimmed, nonblank and unique per farm. Unit is nonblank. `referencePrice >= 0`; optional `kgPerUnit > 0`; status defaults ACTIVE. PATCH accepts these fields partially; null/omission retains the prior value. INACTIVE types cannot be used for new schedules/actuals.

POST canonical kg rule: after trimming the unit, case-insensitive `kg` always uses `kgPerUnit=1`. Missing/null factor defaults to 1, explicit 1 is accepted, any other positive factor returns 400 with no type/audit/receipt creation. Thus a kg actual's `quantityKg` equals `actualQuantity`. No historical rows are rewritten by this validation.

Unit-change exception to partial-update semantics: any schedule/log reference, including CANCELLED schedules and VOIDED logs, makes a changed unit return 409. For an unused type, changing unit requires an explicit new `referencePrice` (400 if absent). Supply a positive conversion for the new unit or omit/null `kgPerUnit` to reset it to unknown for non-kg units; the previous unit's conversion is never inherited. For `kg` (case-insensitive), PATCH enforces conversion 1: omitted conversion on unit change becomes 1, any supplied value other than 1 returns 400. Same-unit price/conversion corrections remain allowed and affect only new log snapshots.

Each actual freezes `unit`, `unitPrice`, `quantity` (from request `actualQuantity`), nullable `quantityKg`, and `costAmount`. All arithmetic uses BigDecimal:

```text
costAmount = actualQuantity * referencePrice_at_recording
quantityKg = actualQuantity * kgPerUnit_at_recording, or null without conversion
```

Subsequent type edits and void never overwrite these snapshots. These are input contracts for future expense/FCR work, not calculated expenses or FCR.

## Feeding schedules and actuals

POST `/feeding-schedules`:

```json
{
  "barnId":"11111111-1111-1111-1111-111111111111",
  "feedTypeId":"22222222-2222-2222-2222-222222222222",
  "plannedQuantity":2,
  "scheduledTime":"08:00:00",
  "startDate":"2026-09-10",
  "endDate":"2026-09-10",
  "frequency":"ONCE",
  "assignedMembershipId":null
}
```

Exactly `barnId XOR productionBatchId`, ACTIVE same-farm scope/type, positive planned quantity. ONCE requires equal start/end dates. DAILY allows null end date, otherwise end >= start. Optional assignee must be an ACTIVE same-farm membership with enabled user. Null means unassigned: owner may record against it; worker may not.

PATCH allows partial edits only while the schedule is PLANNED and its first occurrence remains in the future. It does not rewrite an already-started DAILY definition; cancel it and create a replacement for changed future work. Null/omitted fields retain their prior values; a supplied alternate scope replaces the existing scope. Explicit unassignment/clearing an end date is not currently supported by PATCH.

An accepted feeding schedule PATCH reconciles its already-materialized future task dates in the same transaction. Still-valid source/time occurrences keep their task IDs, become/remain PLANNED and follow the new assignee. Obsolete occurrences become CANCELLED without deletion; changing scheduledTime creates missing replacement tasks for already-materialized dates still in range. A subsequent explicit PATCH that restores a previously cancelled future occurrence may reactivate that same ID, with an audit showing old/new status and assignee. COMPLETED and past tasks remain untouched. This reconciliation is exclusive to legitimate PATCH; calling materialize alone never reopens or reassigns existing tasks. The first scheduled occurrence is ensured even if no window was materialized. PATCH rejects over 10,000 existing future tasks or replacement occurrences with 400 and transactional rollback; it does not eagerly expand an unbounded DAILY range.

Cancellation body is only `{"status":"CANCELLED"}`. Arbitrary PLANNED/IN_PROGRESS/COMPLETED transitions are rejected. COMPLETED/CANCELLED schedules are immutable. Cancelling an in-progress DAILY schedule preserves actuals and completed tasks; pending tasks become CANCELLED.

For FCR evidence, cancellation does not erase already-due feeding occurrences. The server persists a business-time cancellation cutoff (V10); occurrences at or before it still require an ACTIVE actual in the assessed period. Later occurrences are excluded. Legacy cancelled schedules with an unknown cutoff retain conservative occurrence checks. This evidence rule does not reopen cancelled tasks or permit new actuals against a cancelled schedule.

POST `/daily-feed-logs`:

```json
{
  "barnId":"11111111-1111-1111-1111-111111111111",
  "feedTypeId":"22222222-2222-2222-2222-222222222222",
  "scheduleId":"33333333-3333-3333-3333-333333333333",
  "occurrenceAt":"2026-09-10T08:00:00",
  "actualQuantity":2,
  "fedAt":"2026-09-10T08:30:00",
  "note":"Morning feeding"
}
```

Run this example only after that business time. Direct recording omits both `scheduleId` and `occurrenceAt`. Scheduled recording requires scope and feed type to match; occurrence date must be in range and time equal scheduledTime. Neither occurrence nor actual may be future, and actual cannot precede occurrence. Worker must be the scheduled assignee; owner can record any valid same-farm schedule.

A partial unique index allows only one ACTIVE result per schedule/occurrence, regardless of idempotency key. ONCE completes on recording. Bounded DAILY completes only when every occurrence has an ACTIVE result; otherwise it is IN_PROGRESS after any result. Unbounded DAILY remains IN_PROGRESS after results. After void, non-cancelled status is recalculated (PLANNED when no active results remain).

POST `/daily-feed-logs/{id}/void`:

```json
{"reason":"Wrong quantity; replace with corrected actual"}
```

Voiding retains the complete snapshot, records actor/time/reason and audit, and frees that occurrence for a new corrected result. A non-cancelled corresponding task reopens; a cancelled source's voided task becomes CANCELLED. Voiding does not reactivate a cancelled schedule; it still refuses new actuals.

## Care schedules and actuals

POST `/care-schedules`:

```json
{
  "cattleId":"44444444-4444-4444-4444-444444444444",
  "taskContent":"Inspect skin",
  "scheduledAt":"2026-09-10T09:00:00",
  "priority":"NORMAL",
  "assignedMembershipId":null
}
```

Exactly `barnId XOR cattleId`. Individual cattle must be ACTIVE and not deleted; barn must be ACTIVE and contain ACTIVE nondeleted cattle. Priority: LOW/NORMAL/HIGH/URGENT. Assignment and future-only partial edits follow feeding rules. Cancellation cannot remove completed history.

POST `/care-records`:

```json
{
  "cattleId":"44444444-4444-4444-4444-444444444444",
  "scheduleId":"55555555-5555-5555-5555-555555555555",
  "performedAt":"2026-09-10T09:30:00",
  "content":"Inspected skin and cleaned coat",
  "result":"No visible lesion",
  "note":"Routine care"
}
```

Direct recording omits scheduleId. Actual must not be future; scheduled actual cannot precede scheduledAt. A cattle-scoped actual must be on or after its intake date (same-day midnight is valid). Earlier dates return `400 INVALID_INPUT` without writing a record, audit, change log or command receipt; Sync `CARE_RECORD_CREATE` returns `REJECTED/INVALID_INPUT` without a Sync receipt, so a corrected retry can use the same operation ID. Scope and assignment must match a nonterminal schedule. One record completes the schedule and corresponding assigned task atomically. Records are immutable; no care void endpoint exists in this task.

## Minimal task materialization and history

Task assignee is NOT NULL at database level. Unassigned schedules have no task; owner actuals remain valid independently of tasks. Initial assignment creates the first occurrence task. Each assigned feeding result ensures its own occurrence task exists and completes it; DAILY also ensures the next in-range occurrence task exists. Out-of-order submissions do not reopen an occurrence that already has an ACTIVE result. Cancellation/update retain cancelled task rows for audit.

The UI should explicitly POST the selected date window before GET/list so missed prior actuals cannot hide later tasks. GET remains read-only; no background scheduler is included. Clients can still record a valid explicit occurrence without a pre-existing task.

POST `/work-tasks/materialize`, requiring the same headers and command receipt rules:

```json
{"from":"2026-01-01","to":"2026-01-31"}
```

Both fields are required LocalDate values. The range is inclusive, ordered, and contains 1–31 days. It may cover past or future business dates. Eligible sources are same-farm non-CANCELLED ONCE/DAILY feeding schedules intersecting the window and care schedules whose scheduledAt date is in it. Only assigned schedules with ACTIVE membership and enabled assignee are selected; workers only select their own assignments, owners all eligible assignments. Unassigned schedules are never assigned artificially.

Example `data` response (integer counts):

```json
{"from":"2026-01-01","to":"2026-01-31","matchedSchedules":2,"matchedOccurrences":32,"createdTasks":30}
```

Limits are combined across source types: at most 1,000 matching schedules and 10,000 matching occurrences, including occurrences already represented by tasks. Excess returns 400 before the first task/audit write; the transaction creates no receipt on rejection. Narrow the window when limits are exceeded. Candidate loading is capped at 1,001 rows as an overflow sentinel before date expansion.

The command runs under the unchanged farm lock/receipt guard. Stable farm/source/time uniqueness prevents duplicate tasks across keys. Only missing rows are inserted; existing PLANNED/COMPLETED/CANCELLED tasks are untouched. A newly inserted task is COMPLETED if its actual already exists, otherwise PLANNED. No actual log/record or schedule state is synthesized. Each new task has a CREATE audit; each successful non-replayed command has a WORK_MATERIALIZATION/MATERIALIZE summary audit, including zero-insert commands. Same-key replay returns the original counts without new writes; a new key reports newly inserted rows (often zero).

Operations writes emit actor/action/source/time audit rows. Cattle `hasOperations` now includes individual/barn care schedules/results and barn/batch feed history (including voided history); profile deletion and batch reassignment cannot invalidate these references. The guard is intentionally conservative for cattle currently in a referenced barn/batch.
