# UC39 — Platform regional export

`GET /api/v1/admin/stats/regions/export`

Requires bearer authentication and `SUPER_ADMIN`. No farm selection is required;
`X-Farm-Id` does not grant access or change the platform-wide aggregate scope.
Owners and workers are forbidden. No provider calls, database mutations, or file
storage are performed by the endpoint.

## Query contract

| Parameter | Contract |
| --- | --- |
| `format` | Required, exactly `PDF` or `XLSX` (case-sensitive). |
| `scope` | Optional, `vn` (default) or `world`. |
| `from`, `to` | Optional as a pair, ISO-8601 instants; `from < to`, at most 366 days. If both are omitted, use the existing summary service's latest 30-day window. |

Unknown and repeated query parameters are rejected with `400 INVALID_INPUT`.
Date parsing and scope/window semantics match `GET /admin/stats/regions`.
Use explicit identical timestamps on both endpoints for exact filter parity;
separate requests with omitted timestamps naturally resolve different instants.

## Content and scope

The export calls `PlatformStatsService.get` once, then renders its detached result
with the existing `ReportExportRenderer` (PDFBox, bundled Noto Sans, Apache POI).
It does not call farm financial reporting services or recompute database queries.

- `vn`: current Vietnamese farms grouped by province; subscription revenue grouped
  by province captured when the settlement was applied.
- `world`: current farms grouped by country; subscription revenue grouped by the
  country captured at settlement application.
- `totalFarms` counts all current farms in each bucket, regardless of creation date
  or current farm status. `newFarms` uses creation time in `[from,to)`.
- `subscriptionRevenueVnd` includes only `APPLIED` settlements in `VND` whose
  `applied_at` is in `[from,to)`. It is not cattle-sales or farm-business revenue.
- Existing `UNKNOWN` buckets are retained unchanged. Empty input produces no
  invented buckets and zero summary totals.

Columns: `code`, `name`, `totalFarms`, `newFarms`, `subscriptionRevenueVnd`.
Metadata: `scope`, resolved `from`/`to`, `currency=VND`, `recordCount`, and the exact
sums of all three numeric columns. Sums use arbitrary-precision integers. Excel
numbers exceeding safe precision are stored as text by the shared renderer;
formula-like names remain string cells, never formulas.

XLSX has `Metadata` and `Data` sheets. PDF includes the same metadata and every
regional record, with Vietnamese text support and pagination. No farm names/IDs,
users, cattle, expenses, sales, payment identifiers, or provider payloads are added.

## HTTP behavior

Success is a binary attachment, not an `ApiResponse` JSON envelope. Content types:
`application/pdf` or
`application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`.
Headers include `Content-Disposition: attachment`, `Content-Length`,
`Cache-Control: no-store`, and `X-Content-Type-Options: nosniff`.

Errors retain the existing JSON `ApiResponse` contract: 400 invalid input/rendering
limits, 401 unauthenticated/disabled account, 403 non-admin, 429 rate/capacity limit.
The endpoint follows the existing export limit of 10 requests per 60 seconds per
resolved client IP, with at most two regional exports in flight per application
instance. Capacity is released on success and failure. Shared renderer limits
(content/cell size and PDF pages) still apply; rendering happens after the summary
service's read-only transaction returns.

## Verification boundary

Focused tests: `PlatformRegionalExportRenderingTest`,
`PlatformRegionalExportIntegrationTest`, `PlatformRegionalExportEmptyIntegrationTest`.
The empty endpoint test stubs only the upstream summary to avoid clearing shared
test data. Nonempty scope/date/revenue parity and access roles use real PostgreSQL
and JWT authentication. Test fixtures are rolled back. No UI/device acceptance or
all-41-UC completion is implied. See the task handoff for actual RED/GREEN results.

### Observed 2026-09-27

- RED: renderer tests 3/3 failed on the missing regional renderer; endpoint tests
  8/8 failed on the missing route (`NoResourceFoundException`). The empty endpoint
  test initially failed on test authentication, then was changed to real JWT and
  rerun: expected 200, actual 500 from the same missing route, before GREEN.
- GREEN: all 12 export tests passed (3 renderer, 8 real-DB endpoint, 1 empty-input
  endpoint). Real PDF parsing and XLSX cell assertions ran, including Unicode,
  numeric precision, UNKNOWN, half-open date/filter parity and rate limiting.
- Combined requested run: 27 tests, 5 failures and 1 error. Profile passed 5/5;
  account/audit tests were not all green because the existing test schema lacked
  `user_status_audit_logs`. Flyway was deliberately disabled; applying V56 and
  rerunning account/audit and full regression belong to the main task.
- Command selection: `-Dtest=PlatformRegionalExport*,ProfileIntegrationTest,PlatformAccountIntegrationTest,PlatformAccountConcurrencyTest,PlatformAuditIntegrationTest`.
- Standalone OpenAPI YAML parsed successfully with the locally installed YAML
  parser. This is syntax/structure checking, not a complete OpenAPI validator.
- Not covered here: full-suite regression, visual/manual download acceptance,
  regional-export concurrency stress testing, and all-41-UC acceptance.

Main-task verification supersedes the worker's migration-disabled run: focused
export tests passed with Flyway enabled; full Core regression completed with
1013 tests, zero failures/errors and 10 opt-in skips. Manual download/FE acceptance
and multi-instance load remain unverified. See the backend completion plan for
the current consolidated evidence.

`PlatformRegionalExportCapacityTest` additionally verifies deterministic two-slot
saturation and release after upstream errors; it is not a throughput benchmark.
