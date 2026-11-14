# L02/L03 — owner lifecycle recovery

Worktree: `D:/KLTN/smart-cattle/tmp/payment-history-worktree`.
Authority: approved L02/L03 decisions in the canonical 2026-11-13 backend redundancy/lifecycle audit and worktree progress ledger.

Status: **focused L02/L03 and contract GREEN confirmed from main-owned batch7; source/tests frozen for main's integration and final review**. This worker did not run Maven, javac, database writes, provider calls, commit or push; it read main's actual test log.

## Main execution gate

Focused classes (main owns Maven and the test database):

- `AssignedFieldRequestClosureIntegrationTest`
- `CancelledFeedReplacementIntegrationTest`

Both use `LifecycleTestSupport`, one random `AgentQuotaTestSchema` per concrete class through `@DynamicPropertySource`, and `@AfterAll` schema drop. `DedicatedTestDatabase` rejects a non-test database/port before context creation. `@DirtiesContext(AFTER_CLASS)` closes each context/pool after the class. Redis database 15 and the fixed operations business clock (2026-09-09 22:00 Asia/Ho_Chi_Minh) follow existing feeding tests. Use the existing main-controlled test configuration: PostgreSQL 15432 / Redis 16379, not development ports. Never print credentials. `/test/farms` uses existing test-classpath `VerifiedFarmTestFixtureController` and `VerifiedFarmTestFixtureSecurity`, scanned by the ordinary `@SpringBootTest` application just as in `FeedingCareIntegrationTest`; no production security exception or new fixture route is added. Fault-injection constraints apply to one fixture farm in the validated dynamic schema and are dropped in `finally`; concurrent HTTP tests shut down their owned executor.

Observed RED in `tmp/audit-batch-4.log`: closure 10 run / 10 failures on missing route (404); feed replacement 15 run / 14 missing-route failures and 1 fixture error. The fixture error was reactivating a cancelled schedule while retaining its cutoff, correctly rejected by `ck_feeding_cancellation_cutoff`. That fixture now clears the cutoff when representing an active schedule. The production constraint and old migration are unchanged. Main explicitly authorized implementation based on the 14 genuine L03 feature failures; the fixture error is not counted as behavioral RED.

### Main-owned GREEN evidence — batch7

Verified in `tmp/audit-batch-7.log`, completed **2026-11-14 05:26:59 +07:00**, `BUILD SUCCESS` (main reports exit 0), duration 03:22:

| Test class | Run | Failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: |
| AssignedFieldRequestClosureIntegrationTest | 10 | 0 | 0 | 0 |
| CancelledFeedReplacementIntegrationTest | 15 | 0 | 0 | 0 |
| LifecycleRecoveryOpenApiContractTest | 3 | 0 | 0 | 0 |
| OpenApiReferenceIntegrityTest | 1 | 0 | 0 | 0 |

Entire selected batch: **258 run, 0 failures, 0 errors, 0 skipped**, including separate Gateway/Agent/provider regression classes. This is a focused batch, **not full Core or full-system acceptance**. Flyway applied V156/V157 successfully in the isolated lifecycle test schemas, reaching v157; shutdown of the lifecycle Spring contexts/Hikari pools is visible in the log. The tests use schema teardown and owned executor cleanup as described above.

Batch6 stopped at **testCompile**, not a behavioral failure: `LifecycleRecoveryOpenApiContractTest.java:101` had AssertJ wildcard-capture rejection of `contains(String,String)`. The test-only fix maps `$ref` values to `String` before the assertion. Batch7 then compiled and ran all 3 contract cases successfully. YAML parsing and Java syntax-only checks did not establish Java type correctness and were never equivalent to compilation.

Main is continuing integration/final review. Related broader suites such as `FieldRequestIntegrationTest`, `FieldRequestServiceTest`, `FeedingCareIntegrationTest`, `ExpenseFcrIntegrationTest`, `SyncOperationProjectionSerializationIntegrationTest` and architecture/full-Core checks are **not claimed as batch7 results**. Their acceptance remains main-owned unless separately evidenced. The new record components retain old Java constructors and omit null additive audit/link fields on ordinary HTTP serialization.

## Additive HTTP contract under existing `/api/v1` context

All commands require `Authorization`, selected `X-Farm-Id`, `Idempotency-Key`, current farm-owner authority and writable subscription admission. Responses use existing `ApiResponse<T>` / error handling. No Worker, Sync or Agent authority is widened.

### `POST /field-requests/{id}/close` — 200

Body: `{"expectedVersion":1,"reason":"Task cancelled; no move recorded"}`.

Only an `ASSIGNED` request whose same-farm linked task is `CANCELLED` is eligible. Require nonblank reason, at most 500 characters, and current version. Transition request to `CANCELLED`; preserve original assignment decision, actor/time and task link. Add separately readable `closeReason`, `closedBy`, `closedAt` audit metadata; increment version once. Do not create movement, revive tasks or mutate cattle, including cattle independently sold/moved. Requester cancellation of ordinary `PENDING` requests remains unchanged; existing F07 completion/timestamp guard in `record()` stays intact.

Coverage: owner closure, assignment/closure audit separation, reason/version, noncancelled task rejection, sold cattle, same-key replay, changed-body conflict, current-role recheck, Worker/foreign-farm rejection, concurrent version winner.

No extra notification is emitted by `/close`. Existing `FieldRequestNotificationRepository.recipients` only accepts decision statuses ASSIGNED/COMPLETED/REJECTED, not CANCELLED. The original `ASSIGN_TASK` decision and its actor/time remain historical assignment evidence, not a new closure event. Calling the existing publisher would not implement a generic closure notification. Clients read the new closure metadata through request detail/list; a new notification type/template is outside this change.

### `POST /daily-feed-logs/{id}/replace` — 201

Body: `{"actualQuantity":60,"fedAt":"2026-09-01T08:30:00","reason":"Correct measured quantity"}`.

Source must be a `VOIDED` scheduled actual on a `CANCELLED` schedule with a known cancellation cutoff, and the original occurrence must be **strictly before** that cutoff. Derive farm, schedule, scope, feed type and occurrence identity from the predecessor; clients cannot move the occurrence. Validate corrected actual time is not before the occurrence or in the future. Preserve historical price/unit/conversion snapshots rather than reprice history from today's catalog. New actual exposes `predecessorId` and `replacementReason`; never rewrite the predecessor. One durable successor per predecessor; use the existing farm command lock, replay semantics and database uniqueness as backstops.

Keep schedule cancelled and cutoff unchanged. Preserve existing work occurrence identity, started/completed chronology; create no new work and release no future obligation. Ordinary `createLog` must still reject a cancelled schedule, including for the assigned Worker. Expense creation, confirmation invalidation, batch revision, actual/link, audit and command receipt belong to one transaction. FCR must recognize the active linked occurrence but require fresh feed attestation after correction.

Coverage: predecessor immutability/link, historical occurrence clock and pricing, cutoff absent/equal/after, direct-log/active-schedule/active-predecessor rejection, Worker/BOLA/current-role checks, invalid body, replay/no fork, concurrent replacement winner, expense/FCR, atomic rollback on expense or confirmation failure with same-key retry.

The replacement never calls `WorkService.occurrence` or any schedule-status writer. It copies the original occurrence, scope, unit, unit price, note and recorded kg/quantity ratio directly in the feed-owned INSERT SELECT. Unknown kg conversion remains unknown. For a corrected `fedAt` in another period, both the original and corrected periods are invalidated in the same transaction. A subsequent error rolls back the successor, expense, revision/invalidation, audit, sync publication and receipt together. To correct a replacement again, void that successor and replace it; do not branch from an already-consumed predecessor, even when its successor has been voided.

### Reviewed actual-time and FCR boundary (no invented closing-period policy)

- Ordinary `FeedService.createLog` uses `OperationsPolicy.scope` for selected-farm identity, exactly-one scope and current ACTIVE status, plus `actual` for a nonfuture `fedAt`. Scheduled creation additionally validates the approved occurrence and requires `fedAt >= occurrenceAt`; it does **not** compare actual time against batch start/expected end or a sales/accounting closing period. Batch `expectedEndDate` is planned metadata, not an actual feed posting cutoff. Sale/cattle membership changes do not create such a feed timestamp guard.
- Historical replacement intentionally derives the same-farm scope from the predecessor instead of requiring today's batch/barn/feed/assignee to remain ACTIVE. It does not create new scope, schedules or work. There is no new batch/sales closing-period guard: retain the existing `original occurrence <= corrected fedAt <= business now` validation plus the separately approved strict occurrence-before-cancellation-cutoff requirement.
- `FcrRepository.evidence` uses cattle membership and weight boundaries for the requested period. Feed totals require an ACTIVE actual with `fed_at` in `[from,to)`; a scheduled occurrence in that period is complete only if its ACTIVE actual is also in that period. Therefore moving `fedAt` outside a previous FCR period may leave that period `INCOMPLETE_SCHEDULE_OCCURRENCES`, even after fresh attestation. This is existing missing-evidence semantics, not a promise the correction restores every historical FCR period. Do not silently move the source occurrence or fabricate feed into the original period to force a ratio.
- Source expense `incurred_date` follows corrected `fedAt::date`. Both affected confirmation periods are invalidated atomically; consumers must re-evaluate the desired reporting window. No guarantee is made that a batch lacking membership/weights or a single window containing both occurrence and actual will have a computable FCR.

## Change boundaries and risk

Only fieldrequest and operations/feed production files, their tests, this dedicated API document, and two new migrations were edited. `V155` belongs to financial work and is untouched:

- `V156__assigned_field_request_closure.sql`: separate closure audit fields with closure-shape constraint; existing assignment/cattle invariants remain.
- `V157__cancelled_feed_actual_replacement.sql`: same-farm self-FK, one-successor uniqueness and replacement shape/chronology constraint; existing active-occurrence uniqueness remains.

No historical migrations, shared operations/fcr/expense/work implementations, central README/ledger, FE, `.env` or provider integrations were edited. Main may copy this status into its ledger.

Subsequent explicit contract authorization: `openapi-field-requests-v1.yaml` now documents `/close`, `CloseRequest` and optional closure audit fields. Only `/daily-feed-logs/{id}/replace`, `ReplaceRequest` and `FeedLog` were added in `openapi-core-v1.yaml`; the parent's HealthIndex/history changes remain. `LifecycleRecoveryOpenApiContractTest` adds 3 context-free checks of actual handler bindings, typed input/output field sets and legacy response properties. The old external `openapi-operations-v1.json` was not edited. Both the new contract class and `OpenApiReferenceIntegrityTest` passed in main's batch7.

GitNexus binding: repository `smart-cattle` at canonical `D:/KLTN/smart-cattle`, index `6a65fdd95d86bba4ff76da36a6b2e1230e74683c`, not worktree HEAD `f21714d`. Query reports missing FTS. Requested upstream class impacts: `FieldRequestService` has one direct importer (controller); `FeedService` has four direct importers (SyncPushWorker, OperationsReadTools, ScheduleActionTools, ActualRecordTools) plus indirect BusinessActionRegistry. Graph reports LOW/zero process membership; this stale result is not evidence of no runtime impact. Manual source trace additionally covers controllers, FarmCommandGuard/row locking and receipts, WorkTaskLifecycleService, WorkService occurrence/cancellation handling, SourceExpenseService, FeedConfirmationService and FcrRepository historical occurrence SQL. Treat L03 as **HIGH risk** due to finance/FCR chronology and rollback boundaries. Run symbol-specific impact before any existing production symbol edit.

Additional pre-edit impacts were requested for both controllers/repositories, `FieldRequestRepository.map` and `withCattle`, and the two changed records. `map` has 3 direct callers; `withCattle` has 2, affecting request list/detail/lock reads. Records `FieldRequestView` and `FeedLog` were unresolved (`UNKNOWN`) in the stale index; source tracing found repository construction, the existing F07 unit fixture and Sync projection fixture. Their prior constructors were retained. New commands do not change existing create/record/void implementations.

Current verification: batch-4 RED and batch7 GREEN logs read, manual command/transaction/query/constructor review and `git diff --check` (including new files). The pre-existing F07 body change in FieldRequestService remains untouched. Focused compile, isolated migrations and L02/L03/contract GREEN are evidenced above; broader integration/final review and full acceptance remain main-owned and are not claimed complete. No background process was started by this worker. Only this handoff is updated after the batch7 result; production source, migrations, tests and OpenAPI remain frozen.

Preflight contract verification: existing local js-yaml parsed 50 reachable YAML/JSON contracts and resolved 3132 local references successfully (including the field-request supplement); tree-sitter-java found no syntax error in `LifecycleRecoveryOpenApiContractTest`. No packages were installed, no remote reference was fetched and this worker did not run Java compilation. These were syntax/reference checks only; actual compile/JUnit evidence comes from main's batch7, not this preflight. The source body/SQL of L02/L03 was not changed by the timeline/notification review.
