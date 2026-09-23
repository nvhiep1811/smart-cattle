# Phase 2C.3c — Farm status audit history

## Scope and API

`GET /api/v1/admin/farms/{id}/status-history`

Read-only, `SUPER_ADMIN` only, enforced at controller and service. Returns status-transition
audit for exactly the selected farm. Farm members cannot read platform audit reasons, even
for their own farm. The current platform role is resolved by existing JWT authentication.

This endpoint reuses the V29 audit table and prior farm metadata/not-found handling. No new
migration, status mutation, payment action or operational-data access is introduced.

## Response

`ApiResponse<PageResponse<PlatformFarmAuditView>>`, where each item contains:

- `id`, `farmId`, `actorId` (UUIDs);
- `fromStatus`, `toStatus`;
- `fromVersion`, `toVersion`;
- `reason` (plain text; UI must not render as HTML);
- `createdAt` (UTC instant).

No user profile, credentials, email, membership or farm operational data is joined into the
response. `actorId` identifies the actor; it is not a snapshot of their current display name.

## Pagination and ordering

- `page`: zero-based, default `0`, minimum `0`.
- `size`: default `20`, range `1..50`.
- Order: `to_version DESC`, newest transition first. Version is unique per farm, so entries
  sharing the same timestamp still have deterministic order. Versions may have gaps because
  other farm metadata edits also advance the version.
- Uses the existing unique `(farm_id, to_version)` index. Offset arithmetic uses `long`.
- Farm existence, row list and count use one repeatable-read transaction. Separate page
  requests are not a persistent snapshot; a new event between requests can shift page offsets.
- An existing farm without audit returns `200` with empty items and zero totals. A page beyond
  available history returns empty items but retains the actual `totalElements` and `totalPages`.
  `SUSPENDED` and `CLOSED` farms remain inspectable.

Errors: `401` unauthenticated; `403` insufficient platform role; `400 / INVALID_INPUT` malformed
UUID or invalid pagination; `404 / FARM_NOT_FOUND` nonexistent farm.

## Handoff

Depends on `2C.3a` metadata and `2C.3b` audit persistence. This is not a general platform audit
browser; no audit editing/deletion, export, date filtering or cross-farm search is included.

Suggested logical commit: `feat(platform): expose paginated farm status history`.
Include the audit view/repository/service/controller, focused integration test, this contract
and roadmap checkpoint only; preserve unrelated staged changes.

## Verification — 2026-09-14

TDD: five endpoint tests initially failed because the route was absent. After implementation,
Maven exited `0`: 6 audit tests plus 33 existing focused regression tests passed, with zero
failures/errors/skips. Coverage includes farm scoping, explicit fields, order with equal
timestamps, pagination limits/large offset, empty versus missing farm, revoked admin tokens,
member denial and direct service authorization.

Executed on existing local PostgreSQL/Redis test containers. No new migration or container.
Java test processes exited; existing Mockito/JVM agent warnings remain. Results apply to the
current working tree and selected tests, not every backend test or an isolated commit.

Independent read-only review found no must-fix source/test issue. One documentation ambiguity
about totals on out-of-range pages was corrected; the reviewer was closed after reporting.
