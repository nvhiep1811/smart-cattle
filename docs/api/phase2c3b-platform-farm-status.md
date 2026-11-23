# Phase 2C.3b — Suspend/resume farm (UC40)

## Decision and scope

Approved transition: `ACTIVE <-> SUSPENDED`, performed only by `SUPER_ADMIN`.
`CLOSED` is not a valid target; a farm already `CLOSED` cannot be reopened by this API.
The change does not delete farm data, alter membership roles, cancel subscriptions,
pause billing periods, refund money or change payment orders.

## Contract

`PATCH /api/v1/admin/farms/{id}/status`

```json
{
  "status": "SUSPENDED",
  "expectedVersion": 0,
  "reason": "Pending platform review"
}
```

- `status`: required, exactly `ACTIVE` or `SUSPENDED`.
- `expectedVersion`: required nonnegative integer, taken from the most recent farm metadata response.
- `reason`: required nonblank text, at most 500 characters before trimming; stored after trimming.
- Actor comes from the authenticated principal, not the request body.
- Response: standard `ApiResponse<PlatformFarmView>`, including the new status/version.
- Both the controller and service enforce the platform role. Farm ownership is insufficient.

| Result | Meaning |
|---|---|
| 200 | Transition and audit committed; version increased by one |
| 400 / INVALID_INPUT | Invalid/missing fields, invalid UUID or unsupported target |
| 401 | Missing or invalid authentication |
| 403 / FORBIDDEN | Authenticated caller lacks platform authorization |
| 404 / FARM_NOT_FOUND | Farm does not exist |
| 409 / CONFLICT | Stale version, same-state request, closed farm, or integrity conflict |

This is not an idempotency-key endpoint. After an uncertain response, read the farm again;
do not blindly retry using an old version. A successful request replay returns conflict and
does not append a duplicate audit row. A concurrent metadata edit may also invalidate the version.

## Transaction and audit

The service opens one transaction, locks the farm row, validates the version and transition,
updates status/version, and inserts one `farm_status_audit_logs` row. Any audit failure rolls
back the status update. The row lock serializes competing changes for the same farm.

Migration `V29__farm_status_audit.sql` adds the audit table and index without modifying existing
farm data. Audit fields: `id`, `farm_id`, `actor_id`, `from_status`, `to_status`, `from_version`,
`to_version`, `reason`, `created_at` (UTC timestamp). Foreign keys preserve actor/farm links;
constraints restrict transition values and prevent duplicate audit versions.

No audit update/delete or audit-list endpoint is exposed in this slice. Database-administrator
tamper protection and a general platform audit viewer are not claimed here. Render the reason
as plain text in a future UI, not as HTML.

## Access effect and limits

Existing `TenantAccessPolicy` rejects tenant operations unless the farm is `ACTIVE`. Previously
issued member tokens therefore remain unusable for those operations while suspended; after
resume, the usual role/membership checks apply again. Suspension does not disable the account
or prevent access to another authorized active farm or platform metadata.

The boundary is the request's authorization check against committed state. This slice does not
cancel already-authorized in-flight work, invalidate every token, or suspend external payment
webhook processing. Do not present suspension as instantaneous cancellation of all jobs.

## Verification and commit scope

Tests:

- `PlatformFarmStatusIntegrationTest`: transitions/audit, unchanged subscription, stale/repeated
  requests, invalid inputs/closed states, owner/worker and revoked admin, old member tokens.
- `PlatformFarmStatusTransactionIntegrationTest`: two concurrent requests (one 200, one 409),
  real audit foreign-key failure with rollback verified in a fresh transaction, service-level denial.

Test fixtures use the existing local disposable PostgreSQL/Redis environment. Transaction tests
delete only their own UUID-scoped fixtures and close their executor. No application data is used.

Verified 2026-09-14: Maven exit `0`, 33 tests passed with no failures/errors/skips: 5 status,
3 status-transaction, 7 platform-read, 13 foundation and 5 service-plan-admin tests. Migration
V29 applied successfully to the local test schema. A separate read-only review found no
must-fix issue in the scoped source/migration/tests; the reviewer was then closed. Test Java
processes exited. Existing Mockito dynamic-agent/JVM warnings remain; they did not fail tests.
This verifies the current working tree and focused regression group, not an isolated commit,
the entire backend suite, live payment behavior or a production deployment.

Suggested logical commit: `feat(platform): suspend and resume farms with atomic audit`.
Include the four new status Java files, migration V29, two status test files, this contract and
the roadmap checkpoint. This depends on the UC40 read slice (`2C.3a`); preserve other staged work.

Remaining: platform audit read/view scope, other platform/support/chat slices and Phase 2D
offline synchronization. This checkpoint does not close all of Phase 2.
