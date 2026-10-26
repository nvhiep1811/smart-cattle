# Phase 1D health/vaccination — verified implementation contract

Status: Phase1D.2 accepted after scoped review and full `mvn -B -ntp verify` completed2026-09-11T00:15:24+07:00, BUILD SUCCESS:134tests,0failures,0errors,1intentional demo skip;21health/vaccination and29feed/care tests passed. Both review P2 findings are closed. OpenAPI lint has0errors and existing license/localhost/legacy-route warnings. No shared-environment deployment or publicV6 migration performed. Exact requirement authority: task-2-brief.md plus four settled progress rulings.

## Shared envelope and access

Deployment base `/api/v1`; controller mappings below omit context path. Bearer authentication and `X-Farm-Id`. Writes require `Idempotency-Key` (existing guard: 1..128 chars) and run in one farm-locked transaction with receipt and audit. POST creates return 201; PATCH and GET 200; validation400, forbidden403, hidden foreign references404, state conflict409. Existing PageResponse: `data: {items: [...], page: {page, size, totalElements, totalPages}}`. Default page0/size20, size1..50.

## Route mapping

| Collection | Routes | Access |
|---|---|---|
| `/medications` | POST, GET list, GET `/{id}`, PATCH `/{id}` | Owner writes, active members read |
| `/health-records` | POST, GET list, GET `/{id}` | Active members |
| `/treatment-records` | POST, GET list, GET `/{id}` | Active members |
| `/vaccination-schedules` | POST, GET list, GET `/{id}`, PATCH `/{id}` | Owner management; worker reads assigned schedules only |
| `/vaccination-schedules/{id}/targets` | GET list, PATCH `/{targetId}` | Owner/assigned worker; reads filtered before paging |
| `/vaccination-records` | POST, GET list, GET `/{id}` | Active members; scheduled execution additionally owner/assigned worker |

No PUT/DELETE/clinical diagnosis/prescription endpoints. Direct unscheduled vaccination is permitted for active members.

## Request and response fields

- Medication create: `name`, `dosageForm`, `unit`, `basicInstructions`, `withdrawalPeriodDays` >=0, `referencePrice` >=0, `status` ACTIVE/INACTIVE (default ACTIVE). PATCH optional catalog fields. Response includes id/farmId/createdAt/updatedAt. Treatment snapshots do not change with catalog edits.
- Health create: required `cattleId`, `observedAt` LocalDateTime, `symptoms`, `severity` MILD/MODERATE/SEVERE; optional `temperature`, `followUp`, `note`. Severity is a user observation label, not a clinical diagnosis. Response adds id/farmId/createdBy/createdAt.
- Treatment create: `cattleId`, optional `healthRecordId`, optional `medicationId`, required `conditionDescription`, `dosage`, `startedAt`, optional `endedAt`, `result`, `quantityUsed`, `unitPrice`. Response adds immutable `medicationName`, `medicationUnit`, `dosageForm`, `basicInstructions`, `withdrawalPeriodDays`, `unitPrice`, `costAmount` and identity/audit fields. Default price is medication.referencePrice when medication is supplied, with required quantityUsed >0; amount = quantityUsed * unitPrice, rounded once scale2 HALF_UP. Without medication quantity/price/cost are null; explicit medication cost without medication is rejected.
- Schedule create: required `targetScope` FARM/BARN/CATTLE, `barnId` only for BARN, distinct `cattleIds` only for CATTLE (1..500 explicit IDs), `vaccineName`, `preventedDisease`, `plannedDosage`, `scheduledDate` LocalDate, optional `assignedMembershipId`, optional `status` (only PLANNED accepted). Persist resolved active same-farm targets; reject empty expansion. Response identity/audit fields and status PLANNED/IN_PROGRESS/COMPLETED/CANCELLED, without embedding unbounded target arrays.
- Schedule PATCH: optional editable create fields plus `refreshTargets` boolean and `removalReason` text, `status` only CANCELLED client-controlled. Scope changes or explicit cattleIds trigger refresh; explicit refresh uses current scope. Reassignment revalidates/refreshes targets. Preserve completed targets and all target identities, mark removed unperformed targets SKIPPED with nonblank removalReason; may add eligible new targets even after results. Performed vaccine name, prevented disease and planned dosage cannot change. Null/omitted fields retain old values; no explicit unassignment. Changing scope away from BARN removes the now-inapplicable barn reference. Cancelled schedules cannot be edited.
- Target response: id/farmId/scheduleId/cattleId/selected/status/reason and createdAt/updatedAt. PATCH `status` PENDING/POSTPONED/SKIPPED, `reason` required nonblank for POSTPONED/SKIPPED. COMPLETED only via actual. Completed target cannot reset or be rewritten by refresh. Completion derives from every target COMPLETED/SKIPPED. A SKIPPED target requires explicit PENDING before an actual; POSTPONED may be performed with current cattle/time checks. Removed targets require owner reselection before PENDING; reselection itself retains SKIPPED.
- Vaccination actual create: `cattleId`, optional paired `scheduleId`+`targetId`, `vaccineName`, `dosage`, `vaccinatedAt` LocalDateTime, `vaccineLot`, `reaction`, `note`. Response adds identity/createdBy/createdAt. Pair must bind same cattle/farm/schedule, duplicate target409, cancelled schedule409. Actual checks active cattle, intake lower bound and no future. Record/target/work progression/audit/receipt atomic.

## Work-task additive mapping

Nullable `vaccinationScheduleId` on existing WorkTask (parallel to feedingScheduleId/careScheduleId). V5 adds farm-composite FK and exactly-one-source constraint while retaining old two unique occurrence constraints. Existing feed/care materialize source selection, counts, insert-only behavior and request/response remain unchanged. Vaccination work reconciliation is separate from materializer. One aggregate task per assigned schedule; unassigned schedules create no task. Aggregate work may reopen to PLANNED when pending targets are added, with VACCINATION_PROGRESS audit; completed target/actual history stays immutable. No existing field removed or renamed.

## DTO source and verification

Java source authority: `domain/operations/health/HealthDtos.java` and `domain/operations/vaccination/VaccinationDtos.java`; controller mappings in the respective HealthController/VaccinationController. All four rulings are settled. Focused21 passed after valid RED for both review findings. SKIPPED -> POSTPONED returns409 until explicit PENDING. Owner cancellation may retain an inactive historical assignee; explicit assignment requests and non-cancellation edits still require active assignee validation. V6 adds an explicit nonnull cost constraint when medicationId is present, closing V5 SQL CHECK's NULL/UNKNOWN loophole. It does not alter/backfill historical amounts and must not be applied to public by this task. See task-2-report.md for final fullverify evidence. No expense/FCR writes are included.
